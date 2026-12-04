package ee.tuleva.onboarding.banking.seb;

import static org.springframework.http.MediaType.APPLICATION_XML_VALUE;

import ee.tuleva.onboarding.banking.ManagementCompanies;
import ee.tuleva.onboarding.banking.seb.fetcher.CurrentDayFetches;
import ee.tuleva.onboarding.banking.seb.fetcher.SebStatementFetcher;
import ee.tuleva.onboarding.banking.seb.fetcher.SebStatementFetchingScheduler;
import ee.tuleva.onboarding.banking.seb.fetcher.StatementCoverage;
import ee.tuleva.onboarding.banking.seb.listener.SebBankStatementListener;
import ee.tuleva.onboarding.banking.seb.listener.SebReconciliationListener;
import ee.tuleva.onboarding.banking.seb.processor.PensionFundEntryClassifier;
import ee.tuleva.onboarding.banking.seb.processor.PensionFundStatementProcessor;
import ee.tuleva.onboarding.banking.seb.processor.SebStatementRouter;
import ee.tuleva.onboarding.banking.seb.processor.SuspenseReclassificationService;
import ee.tuleva.onboarding.banking.seb.processor.UnderlyingFundFeeMoveService;
import ee.tuleva.onboarding.banking.seb.reconciliation.SebReconciliator;
import java.io.File;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.util.Collections;
import javax.net.ssl.SSLContext;
import lombok.RequiredArgsConstructor;
import lombok.SneakyThrows;
import lombok.extern.slf4j.Slf4j;
import org.apache.hc.client5.http.config.ConnectionConfig;
import org.apache.hc.client5.http.config.RequestConfig;
import org.apache.hc.client5.http.impl.classic.HttpClients;
import org.apache.hc.client5.http.impl.io.PoolingHttpClientConnectionManagerBuilder;
import org.apache.hc.client5.http.ssl.DefaultClientTlsStrategy;
import org.apache.hc.client5.http.ssl.TlsSocketStrategy;
import org.apache.hc.core5.ssl.SSLContexts;
import org.apache.hc.core5.util.Timeout;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Profile;
import org.springframework.core.retry.RetryPolicy;
import org.springframework.core.retry.RetryTemplate;
import org.springframework.http.client.HttpComponentsClientHttpRequestFactory;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.HttpServerErrorException;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

@Configuration
@Slf4j
@RequiredArgsConstructor
@EnableConfigurationProperties({SebGatewayProperties.class, SebAccountConfiguration.class})
@ConditionalOnProperty(prefix = "seb-gateway", name = "enabled", havingValue = "true")
@Import({
  SebGatewayClient.class,
  SebBankAccounts.class,
  SebPaymentRequestListener.class,
  SebBankStatementListener.class,
  ManagementCompanies.class,
  PensionFundEntryClassifier.class,
  PensionFundStatementProcessor.class,
  SuspenseReclassificationService.class,
  UnderlyingFundFeeMoveService.class,
  SebStatementRouter.class,
  SebReconciliator.class,
  SebStatementFetcher.class,
  CurrentDayFetches.class,
  StatementCoverage.class
})
public class SebGatewayConfiguration {

  private final SebGatewayProperties properties;

  @Bean
  @SneakyThrows
  public KeyStore sebGatewayKeyStore() {
    KeyStore keyStore = KeyStore.getInstance("PKCS12");
    keyStore.load(
        new File(properties.keystore().path()).toURI().toURL().openStream(),
        properties.keystore().password().toCharArray());
    return keyStore;
  }

  @Bean
  @SneakyThrows
  public SebHttpSignature sebHttpSignature(KeyStore sebGatewayKeyStore) {
    PrivateKey privateKey = extractPrivateKey(sebGatewayKeyStore);
    X509Certificate certificate = extractCertificate(sebGatewayKeyStore);
    String keyId = SebHttpSignature.buildKeyId(certificate);
    log.info("SEB Gateway HTTP Signature keyId: {}", keyId);
    return new SebHttpSignature(privateKey, keyId);
  }

  @SneakyThrows
  private X509Certificate extractCertificate(KeyStore keyStore) {
    return (X509Certificate) keyStore.getCertificate(getSingleKeyAlias(keyStore));
  }

  @SneakyThrows
  private String getSingleKeyAlias(KeyStore keyStore) {
    var keyAliases =
        Collections.list(keyStore.aliases()).stream()
            .filter(alias -> isKeyEntry(keyStore, alias))
            .toList();

    if (keyAliases.isEmpty()) {
      throw new IllegalStateException("No key entry found in keystore");
    }
    if (keyAliases.size() > 1) {
      throw new IllegalStateException(
          "Multiple key entries in keystore: " + String.join(", ", keyAliases));
    }
    return keyAliases.getFirst();
  }

  @SneakyThrows
  private boolean isKeyEntry(KeyStore keyStore, String alias) {
    return keyStore.isKeyEntry(alias);
  }

  @Bean
  SebTlsStrategyFactory sebTlsStrategyFactory() {
    return DefaultClientTlsStrategy::new;
  }

  @Bean
  @SneakyThrows
  public RestClient sebGatewayRestClient(
      KeyStore sebGatewayKeyStore, SebTlsStrategyFactory tlsStrategyFactory) {
    SSLContext sslContext =
        SSLContexts.custom()
            .loadKeyMaterial(sebGatewayKeyStore, properties.keystore().password().toCharArray())
            .build();

    var connectionConfig =
        ConnectionConfig.custom().setConnectTimeout(Timeout.ofSeconds(5)).build();

    var connectionManager =
        PoolingHttpClientConnectionManagerBuilder.create()
            .setTlsSocketStrategy(tlsStrategyFactory.create(sslContext))
            .setDefaultConnectionConfig(connectionConfig)
            .build();

    var requestConfig = RequestConfig.custom().setResponseTimeout(Timeout.ofSeconds(30)).build();

    var httpClient =
        HttpClients.custom()
            .setConnectionManager(connectionManager)
            .setDefaultRequestConfig(requestConfig)
            .build();

    HttpComponentsClientHttpRequestFactory requestFactory =
        new HttpComponentsClientHttpRequestFactory(httpClient);

    return RestClient.builder()
        .baseUrl(properties.url())
        .requestFactory(requestFactory)
        .defaultHeader("Accept", APPLICATION_XML_VALUE)
        .requestInterceptor(
            (request, body, execution) -> {
              log.info("SEB Gateway: {} {}", request.getMethod(), request.getURI());
              return execution.execute(request, body);
            })
        .build();
  }

  @SneakyThrows
  private PrivateKey extractPrivateKey(KeyStore keyStore) {
    return (PrivateKey)
        keyStore.getKey(
            getSingleKeyAlias(keyStore), properties.keystore().password().toCharArray());
  }

  @Bean
  RetryTemplate sebGatewayRetryTemplate() {
    var retry = properties.retry();
    var policy =
        RetryPolicy.builder()
            .includes(HttpServerErrorException.class, ResourceAccessException.class)
            .excludes(HttpClientErrorException.class)
            .maxRetries(7)
            .delay(retry.delay())
            .multiplier(retry.multiplier())
            .maxDelay(retry.maxDelay())
            .build();
    return new RetryTemplate(policy);
  }

  @Bean
  @Profile("!staging")
  SebStatementFetchingScheduler sebStatementFetchingScheduler(
      ApplicationEventPublisher eventPublisher,
      CurrentDayFetches currentDayFetches,
      SebBankAccounts sebBankAccounts,
      StatementCoverage statementCoverage,
      Clock clock) {
    return new SebStatementFetchingScheduler(
        eventPublisher, currentDayFetches, sebBankAccounts, statementCoverage, clock);
  }

  @Bean
  SebReconciliationListener sebReconciliationListener(
      SebReconciliator reconciliator, TaskScheduler taskScheduler, Clock clock) {
    return new SebReconciliationListener(
        reconciliator, taskScheduler, clock, properties.reconciliationDelay());
  }
}

@ConfigurationProperties(prefix = "seb-gateway")
record SebGatewayProperties(
    boolean enabled, String url, Keystore keystore, Duration reconciliationDelay, Retry retry) {
  record Keystore(String path, String password) {}

  record Retry(Duration delay, double multiplier, Duration maxDelay) {}
}

@FunctionalInterface
interface SebTlsStrategyFactory {
  TlsSocketStrategy create(SSLContext sslContext);
}
