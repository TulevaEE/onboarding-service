package ee.tuleva.onboarding.investment.report.publishing.wordpress;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class WordPressConfigurationTest {

  private final ApplicationContextRunner contextRunner =
      new ApplicationContextRunner().withUserConfiguration(WordPressConfiguration.class);

  @Test
  void contextStartsWithThePageReaderWhenNoSiteIsConfigured() {
    contextRunner.run(
        context -> {
          assertThat(context).hasNotFailed();
          assertThat(context).hasSingleBean(WordPressPageReader.class);
        });
  }

  @Test
  void pageReaderReadsTheConfiguredSiteWithoutCredentials() throws Exception {
    List<Boolean> requestsCarryingCredentials = new CopyOnWriteArrayList<>();
    var server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
    server.createContext(
        "/",
        exchange -> {
          requestsCarryingCredentials.add(
              exchange.getRequestHeaders().containsKey("Authorization"));
          var body = "[{\"id\": 17533, \"acf\": {\"investment_report_file\": null}}]";
          exchange.getResponseHeaders().set("Content-Type", "application/json");
          exchange.sendResponseHeaders(200, body.getBytes(UTF_8).length);
          exchange.getResponseBody().write(body.getBytes(UTF_8));
          exchange.close();
        });
    server.start();
    try {
      contextRunner
          .withPropertyValues(
              "investment-report-publishing.wordpress.api-base=http://127.0.0.1:"
                  + server.getAddress().getPort())
          .run(
              context ->
                  assertThat(
                          context
                              .getBean(WordPressPageReader.class)
                              .investmentReportUrl("tuleva-maailma-aktsiate-pensionifond"))
                      .isEmpty());
    } finally {
      server.stop(0);
    }

    assertThat(requestsCarryingCredentials).containsExactly(false);
  }
}
