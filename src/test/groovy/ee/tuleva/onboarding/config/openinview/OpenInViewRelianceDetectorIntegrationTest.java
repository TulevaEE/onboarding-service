package ee.tuleva.onboarding.config.openinview;

import static ee.tuleva.onboarding.auth.UserFixture.sampleUserNonMember;
import static ee.tuleva.onboarding.config.openinview.OpenInViewRelianceKind.CHANGE_SAVED_BY_LATER_TRANSACTION;
import static ee.tuleva.onboarding.config.openinview.OpenInViewRelianceKind.LAZY_LOAD_IN_LATER_TRANSACTION;
import static ee.tuleva.onboarding.config.openinview.OpenInViewRelianceKind.LAZY_LOAD_OUTSIDE_TRANSACTION;
import static ee.tuleva.onboarding.country.CountryFixture.countryFixture;
import static ee.tuleva.onboarding.ledger.LedgerAccount.AccountPurpose.SYSTEM_ACCOUNT;
import static ee.tuleva.onboarding.ledger.LedgerAccount.AccountType.ASSET;
import static ee.tuleva.onboarding.ledger.LedgerAccount.AssetType.EUR;
import static ee.tuleva.onboarding.ledger.LedgerTransaction.TransactionType.ADJUSTMENT;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;
import static org.springframework.web.servlet.HandlerMapping.BEST_MATCHING_PATTERN_ATTRIBUTE;

import ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwner;
import ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerBalanceEmbeddable;
import ee.tuleva.onboarding.analytics.transaction.unitowner.UnitOwnerRepository;
import ee.tuleva.onboarding.event.EventLog;
import ee.tuleva.onboarding.event.EventLogRepository;
import ee.tuleva.onboarding.ledger.LedgerAccount;
import ee.tuleva.onboarding.ledger.LedgerEntry;
import ee.tuleva.onboarding.ledger.LedgerTransaction;
import ee.tuleva.onboarding.mandate.Mandate;
import ee.tuleva.onboarding.mandate.MandateRepository;
import ee.tuleva.onboarding.mandate.details.RejoinCancellationMandateDetails;
import ee.tuleva.onboarding.mandate.details.RejoinMandateDetails;
import ee.tuleva.onboarding.user.User;
import ee.tuleva.onboarding.user.UserRepository;
import ee.tuleva.onboarding.user.member.Member;
import ee.tuleva.onboarding.user.member.MemberRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.orm.jpa.support.OpenEntityManagerInViewInterceptor;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletWebRequest;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
@Import({OpenInViewRelianceConfiguration.class, OpenInViewRelianceRecorder.class})
class OpenInViewRelianceDetectorIntegrationTest {

  @Autowired EntityManagerFactory entityManagerFactory;
  @Autowired EntityManager entityManager;
  @Autowired PlatformTransactionManager transactionManager;
  @Autowired UserRepository userRepository;
  @Autowired MemberRepository memberRepository;
  @Autowired UnitOwnerRepository unitOwnerRepository;
  @Autowired EventLogRepository eventLogRepository;
  @Autowired MandateRepository mandateRepository;
  @Autowired JdbcClient jdbcClient;
  @Autowired OpenInViewRelianceRecorder recorder;

  TransactionTemplate transaction;
  User user;
  Member member;
  UUID ledgerAccountId;
  UUID ledgerTransactionId;
  Long eventLogId;
  UnitOwner unitOwner;

  @BeforeEach
  void setUp() {
    transaction = new TransactionTemplate(transactionManager);
    user = userRepository.save(sampleUserNonMember().id(null).build());
    member =
        memberRepository.save(
            Member.builder()
                .user(user)
                .memberNumber(9_999_991)
                .createdDate(Instant.parse("2026-11-30T08:00:00Z"))
                .build());
    ledgerAccountId =
        inTransaction(
            () -> {
              var account =
                  LedgerAccount.builder()
                      .name("OPEN_IN_VIEW_RELIANCE_TEST")
                      .purpose(SYSTEM_ACCOUNT)
                      .accountType(ASSET)
                      .assetType(EUR)
                      .build();
              entityManager.persist(account);
              return account.getId();
            });
    unitOwner =
        unitOwnerRepository.save(
            UnitOwner.builder()
                .personalId("38888888888")
                .snapshotDate(LocalDate.parse("2026-11-30"))
                .dateCreated(LocalDateTime.parse("2026-11-30T08:00:00"))
                .balances(new ArrayList<>(List.of(balance("TUK75"))))
                .build());
  }

  @AfterEach
  void cleanUp() {
    jdbcClient
        .sql(
            "DELETE FROM unit_owner_balance WHERE unit_owner_id IN"
                + " (SELECT id FROM unit_owner WHERE personal_id = :personalId)")
        .param("personalId", unitOwner.getPersonalId())
        .update();
    jdbcClient
        .sql("DELETE FROM unit_owner WHERE personal_id = :personalId")
        .param("personalId", unitOwner.getPersonalId())
        .update();
    jdbcClient
        .sql("DELETE FROM ledger.entry WHERE account_id = :id")
        .param("id", ledgerAccountId)
        .update();
    jdbcClient
        .sql("DELETE FROM ledger.transaction WHERE id = :id")
        .param("id", ledgerTransactionId)
        .update();
    jdbcClient
        .sql("DELETE FROM ledger.account WHERE id = :id")
        .param("id", ledgerAccountId)
        .update();
    jdbcClient.sql("DELETE FROM event_log WHERE id = :id").param("id", eventLogId).update();
    jdbcClient
        .sql("DELETE FROM mandate WHERE user_id = :userId")
        .param("userId", user.getId())
        .update();
    jdbcClient
        .sql("DELETE FROM member WHERE user_id = :userId")
        .param("userId", user.getId())
        .update();
    jdbcClient.sql("DELETE FROM users WHERE id = :id").param("id", user.getId()).update();
    assertThat(recorder.failedChecks()).isEmpty();
  }

  @Test
  void lazyReferenceLoadedAfterTheTransactionEndedIsReported() {
    duringRequest(
        "/lazy-reference-after-transaction",
        () -> {
          var loadedMember = inTransaction(this::findMember);
          loadedMember.getUser().getFirstName();
        });

    assertThat(kindsReportedFor("/lazy-reference-after-transaction"))
        .containsExactly(LAZY_LOAD_OUTSIDE_TRANSACTION);
  }

  @Test
  void lazyCollectionLoadedAfterTheTransactionEndedIsReported() {
    duringRequest(
        "/lazy-collection-after-transaction",
        () -> {
          var account = inTransaction(this::findLedgerAccount);
          account.getEntries().size();
        });

    assertThat(kindsReportedFor("/lazy-collection-after-transaction"))
        .containsExactly(LAZY_LOAD_OUTSIDE_TRANSACTION);
  }

  @Test
  void queryOutsideATransactionIsNotReportedBecauseItWorksWithoutOpenInView() {
    duringRequest(
        "/query-outside-transaction",
        () -> userRepository.findByPersonalCode(user.getPersonalCode()).orElseThrow().getEmail());

    assertThat(kindsReportedFor("/query-outside-transaction")).isEmpty();
  }

  @Test
  void reportNamesTheEntityTheEndpointAndTheCodeThatLoadedIt() {
    duringRequest(
        "/report-contents",
        () -> {
          var loadedMember = inTransaction(this::findMember);
          loadedMember.getUser().getFirstName();
        });

    var reliance = reportedFor("/report-contents").getFirst();
    assertThat(reliance.entity()).isEqualTo("User");
    assertThat(reliance.endpoint()).isEqualTo("GET /report-contents");
    assertThat(reliance.location()).contains("OpenInViewRelianceDetectorIntegrationTest");
  }

  @Test
  void changeMadeBetweenTransactionsAndFlushedByTheNextOneIsReported() {
    duringRequest(
        "/change-flushed-by-later-transaction",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          loadedUser.setActive(false);
          inTransaction(() -> memberRepository.count());
        });

    assertThat(reportedFor("/change-flushed-by-later-transaction"))
        .extracting(OpenInViewReliance::kind, OpenInViewReliance::entity)
        .containsExactly(tuple(CHANGE_SAVED_BY_LATER_TRANSACTION, "User"));
  }

  @Test
  void jsonColumnWhoseNumbersOnlyReadBackAsAnotherTypeIsNotReportedAsAChange() {
    duringRequest(
        "/json-numbers-read-back-as-another-type",
        () -> {
          ledgerTransactionId =
              inTransaction(() -> recordTransactionOnTheTestAccount(decimalMetadata())).getId();
          inTransaction(() -> memberRepository.count());
        });

    assertThat(kindsReportedFor("/json-numbers-read-back-as-another-type")).isEmpty();
  }

  @Test
  void mandateWhoseJsonDetailsHaveNoEqualsIsNotReportedWhenALaterTransactionFlushes() {
    duringRequest(
        "/json-details-without-equals",
        () -> {
          inTransaction(() -> mandateRepository.save(rejoinMandate()));
          inTransaction(() -> memberRepository.count());
        });

    assertThat(kindsReportedFor("/json-details-without-equals")).isEmpty();
  }

  @Test
  void mandateDetailsReplacedBetweenTransactionsAreReported() {
    duringRequest(
        "/json-details-replaced-between-transactions",
        () -> {
          var saved = inTransaction(() -> mandateRepository.save(rejoinMandate()));
          saved.setDetails(new RejoinCancellationMandateDetails());
          inTransaction(() -> memberRepository.count());
        });

    assertThat(reportedFor("/json-details-replaced-between-transactions"))
        .extracting(OpenInViewReliance::kind, OpenInViewReliance::entity)
        .containsExactly(tuple(CHANGE_SAVED_BY_LATER_TRANSACTION, "Mandate"));
  }

  @Test
  void changeInsideAJsonColumnMadeBetweenTransactionsIsReported() {
    duringRequest(
        "/json-changed-between-transactions",
        () -> {
          var recorded = inTransaction(() -> recordTransactionOnTheTestAccount(decimalMetadata()));
          ledgerTransactionId = recorded.getId();
          recorded.getMetadata().put("description", "changed between transactions");
          inTransaction(() -> memberRepository.count());
        });

    assertThat(reportedFor("/json-changed-between-transactions"))
        .extracting(OpenInViewReliance::kind, OpenInViewReliance::entity)
        .containsExactly(tuple(CHANGE_SAVED_BY_LATER_TRANSACTION, "LedgerTransaction"));
  }

  @Test
  void changeToAnotherColumnOfAnEntityWhoseJsonOnlyReadsBackAsAnotherTypeIsReported() {
    duringRequest(
        "/json-entity-changed-in-another-column",
        () -> {
          var saved =
              inTransaction(
                  () ->
                      eventLogRepository.save(
                          EventLog.builder()
                              .type("OPEN_IN_VIEW_RELIANCE_TEST")
                              .principal(unitOwner.getPersonalId())
                              .timestamp(Instant.parse("2026-11-30T08:00:00Z"))
                              .data(decimalMetadata())
                              .build()));
          eventLogId = saved.getId();
          saved.setType("OPEN_IN_VIEW_RELIANCE_TEST_CHANGED");
          inTransaction(() -> memberRepository.count());
        });

    assertThat(reportedFor("/json-entity-changed-in-another-column"))
        .extracting(OpenInViewReliance::kind, OpenInViewReliance::entity)
        .containsExactly(tuple(CHANGE_SAVED_BY_LATER_TRANSACTION, "EventLog"));
  }

  @Test
  void decimalChangeInsideAJsonColumnBeyondDoublePrecisionIsReported() {
    duringRequest(
        "/json-decimal-changed-beyond-double-precision",
        () -> {
          var recorded =
              inTransaction(
                  () ->
                      recordTransactionOnTheTestAccount(
                          new HashMap<>(Map.of("navPerUnit", new BigDecimal("1.0")))));
          ledgerTransactionId = recorded.getId();
          recorded.getMetadata().put("navPerUnit", new BigDecimal("1.0000000000000001"));
          inTransaction(() -> memberRepository.count());
        });

    assertThat(reportedFor("/json-decimal-changed-beyond-double-precision"))
        .extracting(OpenInViewReliance::kind, OpenInViewReliance::entity)
        .containsExactly(tuple(CHANGE_SAVED_BY_LATER_TRANSACTION, "LedgerTransaction"));
  }

  @Test
  void entityWhoseJsonOnlyReadsBackAsAnotherTypeFoundAgainAndChangedIsNotReported() {
    duringRequest(
        "/json-entity-found-again-and-changed",
        () -> {
          ledgerTransactionId =
              inTransaction(() -> recordTransactionOnTheTestAccount(decimalMetadata())).getId();
          inTransaction(
              () ->
                  entityManager
                      .find(LedgerTransaction.class, ledgerTransactionId)
                      .getMetadata()
                      .put("description", "changed after it was found again"));
        });

    assertThat(kindsReportedFor("/json-entity-found-again-and-changed")).isEmpty();
  }

  @Test
  void changeMadeBetweenTransactionsAndSavedExplicitlyIsNotReported() {
    duringRequest(
        "/change-saved-explicitly",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          loadedUser.setActive(false);
          inTransaction(() -> userRepository.save(loadedUser));
        });

    assertThat(kindsReportedFor("/change-saved-explicitly")).isEmpty();
  }

  @Test
  void entityFoundAgainAndChangedInTheLaterTransactionIsNotReported() {
    duringRequest(
        "/found-again-and-changed",
        () -> {
          inTransaction(this::findUser);
          inTransaction(
              () -> {
                findUser().setActive(false);
                return null;
              });
        });

    assertThat(kindsReportedFor("/found-again-and-changed")).isEmpty();
  }

  @Test
  void changeMadeBeforeTheEntityIsFoundAgainInTheLaterTransactionIsReported() {
    duringRequest(
        "/changed-then-found-again",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          loadedUser.setActive(false);
          inTransaction(this::findUser);
        });

    assertThat(kindsReportedFor("/changed-then-found-again"))
        .containsExactly(CHANGE_SAVED_BY_LATER_TRANSACTION);
  }

  @Test
  void changeThroughAnEarlierReferenceIsReportedEvenAfterAnEntityReferencingItIsFoundAgain() {
    duringRequest(
        "/change-after-referencing-entity-loads",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          inTransaction(
              () -> {
                findMember();
                loadedUser.setActive(false);
                return null;
              });
        });

    assertThat(kindsReportedFor("/change-after-referencing-entity-loads"))
        .containsExactly(CHANGE_SAVED_BY_LATER_TRANSACTION);
  }

  @Test
  void elementChangedInPlaceBeforeTheEntityIsFoundAgainIsReported() {
    duringRequest(
        "/element-changed-then-found-again",
        () -> {
          var loadedOwner = inTransaction(this::findUnitOwner);
          loadedOwner.getBalances().getFirst().setAmount(new BigDecimal("20.00000"));
          inTransaction(this::findUnitOwner);
        });

    assertThat(reportedFor("/element-changed-then-found-again"))
        .extracting(OpenInViewReliance::kind, OpenInViewReliance::entity)
        .containsExactly(tuple(CHANGE_SAVED_BY_LATER_TRANSACTION, "UnitOwner.balances"));
  }

  @Test
  void changeFlushedByAnUnrelatedTransactionAndSavedExplicitlyLaterIsNotReported() {
    duringRequest(
        "/change-flushed-early-then-saved",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          loadedUser.setActive(false);
          inTransaction(() -> memberRepository.count());
          inTransaction(() -> userRepository.save(loadedUser));
        });

    assertThat(kindsReportedFor("/change-flushed-early-then-saved")).isEmpty();
  }

  @Test
  void changeCommittedByAnUnrelatedTransactionIsReportedWhenTheLaterSaveRollsBack() {
    duringRequest(
        "/change-committed-then-save-rolled-back",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          loadedUser.setActive(false);
          inTransaction(() -> memberRepository.count());
          transaction.executeWithoutResult(
              status -> {
                userRepository.save(loadedUser);
                status.setRollbackOnly();
              });
        });

    assertThat(kindsReportedFor("/change-committed-then-save-rolled-back"))
        .containsExactly(CHANGE_SAVED_BY_LATER_TRANSACTION);
  }

  @Test
  void changedEntityDeletedInTheLaterTransactionIsNotReported() {
    duringRequest(
        "/changed-then-deleted",
        () -> {
          var loadedOwner = inTransaction(this::findUnitOwner);
          loadedOwner.setCountry("EE");
          inTransaction(
              () -> {
                unitOwnerRepository.delete(loadedOwner);
                return null;
              });
        });

    assertThat(kindsReportedFor("/changed-then-deleted")).isEmpty();
  }

  @Test
  void changeFlushedByALaterTransactionThatRolledBackIsNotReported() {
    duringRequest(
        "/change-flushed-then-rolled-back",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          loadedUser.setActive(false);
          transaction.executeWithoutResult(
              status -> {
                entityManager.flush();
                status.setRollbackOnly();
              });
        });

    assertThat(kindsReportedFor("/change-flushed-then-rolled-back")).isEmpty();
  }

  @Test
  void entityRefreshedAndChangedInTheLaterTransactionIsNotReported() {
    duringRequest(
        "/refreshed-and-changed",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          inTransaction(
              () -> {
                entityManager.refresh(loadedUser);
                loadedUser.setActive(false);
                return null;
              });
        });

    assertThat(kindsReportedFor("/refreshed-and-changed")).isEmpty();
  }

  @Test
  void
      entityQueriedAgainAndChangedInTheLaterTransactionIsReportedBecauseQueryResultsCannotBeToldApart() {
    duringRequest(
        "/queried-again-and-changed",
        () -> {
          inTransaction(this::findUser);
          inTransaction(
              () -> {
                userRepository
                    .findByPersonalCode(user.getPersonalCode())
                    .orElseThrow()
                    .setActive(false);
                return null;
              });
        });

    assertThat(kindsReportedFor("/queried-again-and-changed"))
        .containsExactly(CHANGE_SAVED_BY_LATER_TRANSACTION);
  }

  @Test
  void collectionChangedBetweenTransactionsAndFlushedByTheNextOneIsReported() {
    duringRequest(
        "/collection-flushed-by-later-transaction",
        () -> {
          var loadedOwner = inTransaction(this::findUnitOwner);
          loadedOwner.getBalances().add(balance("TUK00"));
          inTransaction(() -> memberRepository.count());
        });

    assertThat(reportedFor("/collection-flushed-by-later-transaction"))
        .extracting(OpenInViewReliance::kind, OpenInViewReliance::entity)
        .containsExactly(tuple(CHANGE_SAVED_BY_LATER_TRANSACTION, "UnitOwner.balances"));
  }

  @Test
  void changeReachedThroughACascadeFromAnEarlierTransactionsEntityIsReported() {
    duringRequest(
        "/change-reached-through-cascade",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          loadedUser.getMember().orElseThrow().setMemberNumber(9_999_992);
          inTransaction(() -> memberRepository.count());
        });

    assertThat(reportedFor("/change-reached-through-cascade"))
        .extracting(OpenInViewReliance::kind, OpenInViewReliance::entity)
        .containsExactly(tuple(CHANGE_SAVED_BY_LATER_TRANSACTION, "Member"));
  }

  @Test
  void changeMadeBeforeTheEntityIsFoundAgainAndSavedIsReported() {
    duringRequest(
        "/changed-then-found-again-and-saved",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          loadedUser.setActive(false);
          inTransaction(
              () -> userRepository.save(userRepository.findById(user.getId()).orElseThrow()));
        });

    assertThat(reportedFor("/changed-then-found-again-and-saved"))
        .extracting(OpenInViewReliance::kind, OpenInViewReliance::entity)
        .containsExactly(tuple(CHANGE_SAVED_BY_LATER_TRANSACTION, "User"));
  }

  @Test
  void changeSavedOnlyThroughACascadeFromAParentFoundAgainIsReported() {
    duringRequest(
        "/change-saved-through-cascade-from-found-parent",
        () -> {
          var loadedUser = inTransaction(this::findUser);
          loadedUser.getMember().orElseThrow().setMemberNumber(9_999_992);
          inTransaction(
              () -> userRepository.save(userRepository.findById(user.getId()).orElseThrow()));
        });

    assertThat(reportedFor("/change-saved-through-cascade-from-found-parent"))
        .extracting(OpenInViewReliance::kind, OpenInViewReliance::entity)
        .containsExactly(tuple(CHANGE_SAVED_BY_LATER_TRANSACTION, "Member"));
  }

  @Test
  void entityCopiedByACascadedMergeAndChangedInTheSameTransactionIsNotReported() {
    jdbcClient.sql("DELETE FROM member WHERE id = :id").param("id", member.getId()).update();
    duringRequest(
        "/cascaded-merge-copy-changed",
        () ->
            inTransaction(
                () -> {
                  var found = userRepository.findById(user.getId()).orElseThrow();
                  found.setMember(
                      Member.builder()
                          .user(found)
                          .memberNumber(9_999_993)
                          .createdDate(Instant.parse("2026-11-30T08:00:00Z"))
                          .build());
                  userRepository.save(found).getMember().orElseThrow().setMemberNumber(9_999_994);
                  return null;
                }));

    assertThat(kindsReportedFor("/cascaded-merge-copy-changed")).isEmpty();
  }

  @Test
  void entityCreatedAndChangedInTheLaterTransactionIsNotReported() {
    duringRequest(
        "/created-and-changed",
        () -> {
          inTransaction(this::findUser);
          inTransaction(
              () -> {
                var created =
                    unitOwnerRepository.save(
                        UnitOwner.builder()
                            .personalId(unitOwner.getPersonalId())
                            .snapshotDate(LocalDate.parse("2026-12-01"))
                            .dateCreated(LocalDateTime.parse("2026-12-01T08:00:00"))
                            .build());
                created.setCountry("EE");
                return null;
              });
        });

    assertThat(kindsReportedFor("/created-and-changed")).isEmpty();
  }

  @Test
  void lazyReferenceFromAnEarlierTransactionLoadedInALaterOneIsReported() {
    duringRequest(
        "/lazy-reference-in-later-transaction",
        () -> {
          var loadedMember = inTransaction(this::findMember);
          inTransaction(() -> loadedMember.getUser().getFirstName());
        });

    assertThat(kindsReportedFor("/lazy-reference-in-later-transaction"))
        .containsExactly(LAZY_LOAD_IN_LATER_TRANSACTION);
  }

  @Test
  void lazyReferenceReachedFromAnEntityFoundAgainInTheLaterTransactionIsNotReported() {
    duringRequest(
        "/lazy-reference-of-entity-found-again",
        () -> {
          inTransaction(this::findMember);
          inTransaction(() -> findMember().getUser().getFirstName());
        });

    assertThat(kindsReportedFor("/lazy-reference-of-entity-found-again")).isEmpty();
  }

  @Test
  void lazyReferenceOfAnEntitySavedInTheLaterTransactionIsNotReported() {
    duringRequest(
        "/lazy-reference-of-saved-entity",
        () -> {
          var loadedMember = inTransaction(this::findMember);
          inTransaction(() -> memberRepository.save(loadedMember).getUser().getFirstName());
        });

    assertThat(kindsReportedFor("/lazy-reference-of-saved-entity")).isEmpty();
  }

  @Test
  void entityFoundByIdWhileAnEarlierTransactionLeftAProxyForItIsNotReported() {
    duringRequest(
        "/found-while-proxy-carried",
        () -> {
          inTransaction(this::findMember);
          inTransaction(() -> findUser().getFirstName());
        });

    assertThat(kindsReportedFor("/found-while-proxy-carried")).isEmpty();
  }

  @Test
  void lazyCollectionFromAnEarlierTransactionLoadedInALaterOneIsReported() {
    duringRequest(
        "/lazy-collection-in-later-transaction",
        () -> {
          var account = inTransaction(this::findLedgerAccount);
          inTransaction(() -> account.getEntries().size());
        });

    assertThat(kindsReportedFor("/lazy-collection-in-later-transaction"))
        .containsExactly(LAZY_LOAD_IN_LATER_TRANSACTION);
  }

  @Test
  void lazyCollectionOfAnEntityFoundAgainInTheLaterTransactionIsNotReported() {
    duringRequest(
        "/lazy-collection-of-entity-found-again",
        () -> {
          inTransaction(this::findLedgerAccount);
          inTransaction(() -> findLedgerAccount().getEntries().size());
        });

    assertThat(kindsReportedFor("/lazy-collection-of-entity-found-again")).isEmpty();
  }

  @Test
  void populatedLazyCollectionFromAnEarlierTransactionLoadedInALaterOneIsReported() {
    ledgerTransactionId = inTransaction(this::recordTwoEntriesOnTheTestAccount);
    duringRequest(
        "/populated-collection-in-later-transaction",
        () -> {
          var account = inTransaction(this::findLedgerAccount);
          inTransaction(() -> account.getEntries().size());
        });

    assertThat(kindsReportedFor("/populated-collection-in-later-transaction"))
        .containsExactly(LAZY_LOAD_IN_LATER_TRANSACTION);
  }

  @Test
  void lazyLoadAfterCommitOfAnEntityFromAnEarlierTransactionIsReported() {
    duringRequest(
        "/after-commit-earlier-entity",
        () -> {
          var loadedMember = inTransaction(this::findMember);
          inTransaction(
              () -> {
                afterCommit(() -> loadedMember.getUser().getFirstName());
                return memberRepository.count();
              });
        });

    assertThat(kindsReportedFor("/after-commit-earlier-entity"))
        .containsExactly(LAZY_LOAD_IN_LATER_TRANSACTION);
  }

  @Test
  void lazyLoadAfterCommitOfAnEntityFromThatTransactionIsNotReported() {
    duringRequest(
        "/after-commit-own-entity",
        () ->
            inTransaction(
                () -> {
                  var loadedMember = findMember();
                  afterCommit(() -> loadedMember.getUser().getFirstName());
                  return null;
                }));

    assertThat(kindsReportedFor("/after-commit-own-entity")).isEmpty();
  }

  @Test
  void workInsideOneTransactionIsNotReported() {
    duringRequest(
        "/single-transaction",
        () ->
            inTransaction(
                () -> {
                  var loadedMember = findMember();
                  loadedMember.getUser().getFirstName();
                  loadedMember.setActive(false);
                  return memberRepository.save(loadedMember);
                }));

    assertThat(kindsReportedFor("/single-transaction")).isEmpty();
  }

  @Test
  void lazyLoadAfterCommitWithoutOpenInViewIsNotReported() {
    var request = requestFor("/after-commit-without-open-in-view");
    RequestContextHolder.setRequestAttributes(request);
    try {
      inTransaction(
          () -> {
            var loadedMember = findMember();
            afterCommit(() -> loadedMember.getUser().getFirstName());
            return null;
          });
    } finally {
      RequestContextHolder.resetRequestAttributes();
    }

    assertThat(kindsReportedFor("/after-commit-without-open-in-view")).isEmpty();
  }

  @Test
  void sessionHeldOpenOutsideAWebRequestIsNotReported() {
    var heldOpen = entityManagerFactory.createEntityManager();
    TransactionSynchronizationManager.bindResource(
        entityManagerFactory, new EntityManagerHolder(heldOpen));
    try {
      var loadedMember = inTransaction(this::findMember);
      loadedMember.getUser().getFirstName();
    } finally {
      TransactionSynchronizationManager.unbindResource(entityManagerFactory);
      heldOpen.close();
    }

    assertThat(recorder.recorded()).filteredOn(reliance -> reliance.endpoint() == null).isEmpty();
  }

  private User findUser() {
    return userRepository.findById(user.getId()).orElseThrow();
  }

  private Member findMember() {
    return memberRepository.findById(member.getId()).orElseThrow();
  }

  private LedgerAccount findLedgerAccount() {
    return entityManager.find(LedgerAccount.class, ledgerAccountId);
  }

  private UUID recordTwoEntriesOnTheTestAccount() {
    return recordTransactionOnTheTestAccount(new HashMap<>()).getId();
  }

  private LedgerTransaction recordTransactionOnTheTestAccount(Map<String, Object> metadata) {
    var ledgerTransaction =
        LedgerTransaction.builder()
            .transactionType(ADJUSTMENT)
            .transactionDate(Instant.parse("2026-11-30T08:00:00Z"))
            .metadata(metadata)
            .build();
    var account = findLedgerAccount();
    ledgerTransaction.getEntries().add(entry(ledgerTransaction, account, "10.00"));
    ledgerTransaction.getEntries().add(entry(ledgerTransaction, account, "-10.00"));
    entityManager.persist(ledgerTransaction);
    return ledgerTransaction;
  }

  private Mandate rejoinMandate() {
    return Mandate.builder()
        .user(user)
        .address(countryFixture().build())
        .metadata(new HashMap<>())
        .details(new RejoinMandateDetails())
        .build();
  }

  private static Map<String, Object> decimalMetadata() {
    return new HashMap<>(
        Map.of("units", new BigDecimal("2"), "navPerUnit", new BigDecimal("2.50")));
  }

  private static LedgerEntry entry(
      LedgerTransaction ledgerTransaction, LedgerAccount account, String amount) {
    return LedgerEntry.builder()
        .transaction(ledgerTransaction)
        .account(account)
        .assetType(EUR)
        .amount(new BigDecimal(amount))
        .build();
  }

  private UnitOwner findUnitOwner() {
    return unitOwnerRepository.findById(unitOwner.getId()).orElseThrow();
  }

  private static UnitOwnerBalanceEmbeddable balance(String securityShortName) {
    return UnitOwnerBalanceEmbeddable.builder()
        .securityShortName(securityShortName)
        .type("UNITS")
        .amount(new BigDecimal("10.00000"))
        .build();
  }

  private <T> T inTransaction(Supplier<T> work) {
    return transaction.execute(status -> work.get());
  }

  private static void afterCommit(Runnable work) {
    TransactionSynchronizationManager.registerSynchronization(
        new TransactionSynchronization() {
          @Override
          public void afterCommit() {
            work.run();
          }
        });
  }

  private void duringRequest(String pattern, Runnable work) {
    var request = requestFor(pattern);
    var openInView = new OpenEntityManagerInViewInterceptor();
    openInView.setEntityManagerFactory(entityManagerFactory);
    RequestContextHolder.setRequestAttributes(request);
    openInView.preHandle(request);
    try {
      work.run();
    } finally {
      openInView.afterCompletion(request, null);
      RequestContextHolder.resetRequestAttributes();
    }
  }

  private static ServletWebRequest requestFor(String pattern) {
    var request = new MockHttpServletRequest("GET", pattern);
    request.setAttribute(BEST_MATCHING_PATTERN_ATTRIBUTE, pattern);
    return new ServletWebRequest(request);
  }

  private List<OpenInViewReliance> reportedFor(String pattern) {
    return recorder.recorded().stream()
        .filter(reliance -> ("GET " + pattern).equals(reliance.endpoint()))
        .toList();
  }

  private List<OpenInViewRelianceKind> kindsReportedFor(String pattern) {
    return reportedFor(pattern).stream().map(OpenInViewReliance::kind).distinct().toList();
  }
}
