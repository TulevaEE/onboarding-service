package ee.tuleva.onboarding.investment.transaction.ingest;

import static org.hibernate.type.SqlTypes.JSON;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.JdbcTypeCode;
import org.jspecify.annotations.Nullable;

@Entity
@Table(name = "investment_order_email_copy")
@Builder
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@AllArgsConstructor(access = AccessLevel.PRIVATE)
@SuppressWarnings("NullAway.Init")
class OrderEmailCopy {

  @Id
  @GeneratedValue(strategy = GenerationType.IDENTITY)
  private @Nullable Long id;

  private String gmailId;

  private Instant sentAt;

  private String fromAddress;

  @JdbcTypeCode(JSON)
  @Column(name = "to_addresses")
  private List<String> toAddresses;

  @JdbcTypeCode(JSON)
  @Column(name = "cc_addresses")
  private List<String> ccAddresses;

  private String subject;

  @JdbcTypeCode(JSON)
  private List<OrderEmailCopyAttachment> attachments;

  private boolean listUnsubscribe;

  private boolean unsubscribeLink;

  private Instant importedAt;
}
