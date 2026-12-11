package ee.tuleva.onboarding.user;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.willAnswer;
import static org.springframework.transaction.annotation.Propagation.NOT_SUPPORTED;

import ee.tuleva.onboarding.user.member.MemberRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.EntityManagerFactory;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.data.jpa.test.autoconfigure.DataJpaTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.orm.jpa.EntityManagerHolder;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronizationManager;

@DataJpaTest
@Transactional(propagation = NOT_SUPPORTED)
@Import(UserJpaTestConfiguration.class)
class MemberRegistrationRaceIntegrationTest {

  private static final int MEMBER_NUMBER_OF_CONCURRENT_REQUEST = 900001;
  private static final int MEMBER_NUMBER_OF_THIS_REQUEST = 900002;

  @Autowired UserService userService;
  @Autowired UserRepository userRepository;
  @Autowired EntityManagerFactory entityManagerFactory;
  @Autowired JdbcClient jdbcClient;
  @MockitoSpyBean MemberRepository memberRepository;

  User user;
  EntityManager requestEntityManager;

  @BeforeEach
  void setUp() {
    user =
        userRepository.save(
            User.builder()
                .firstName("Mari")
                .lastName("Maasikas")
                .personalCode("39802077017")
                .email("mari@example.com")
                .build());
    requestEntityManager = entityManagerFactory.createEntityManager();
    TransactionSynchronizationManager.bindResource(
        entityManagerFactory, new EntityManagerHolder(requestEntityManager));
  }

  @AfterEach
  void cleanUp() {
    TransactionSynchronizationManager.unbindResource(entityManagerFactory);
    requestEntityManager.close();
    jdbcClient
        .sql("DELETE FROM member WHERE user_id = :userId")
        .param("userId", user.getId())
        .update();
    jdbcClient.sql("DELETE FROM users WHERE id = :userId").param("userId", user.getId()).update();
  }

  @Test
  void returnsTheMembershipAConcurrentRequestCommittedForTheSameUserInsteadOfFailing() {
    willAnswer(
            invocation -> {
              commitMembershipFromConcurrentRequest();
              return MEMBER_NUMBER_OF_THIS_REQUEST;
            })
        .given(memberRepository)
        .getNextMemberNumber();

    User registered = userService.registerAsMember(user.getIdOrThrow());

    assertThat(registered.getMemberOrThrow().getMemberNumber())
        .isEqualTo(MEMBER_NUMBER_OF_CONCURRENT_REQUEST);
    assertThat(storedMemberNumbers()).containsExactly(MEMBER_NUMBER_OF_CONCURRENT_REQUEST);
  }

  private void commitMembershipFromConcurrentRequest() {
    jdbcClient
        .sql(
            "INSERT INTO member (user_id, member_number, created_date, active)"
                + " VALUES (:userId, :memberNumber, :createdDate, true)")
        .param("userId", user.getId())
        .param("memberNumber", MEMBER_NUMBER_OF_CONCURRENT_REQUEST)
        .param("createdDate", Timestamp.from(Instant.parse("2026-12-01T10:00:00Z")))
        .update();
  }

  private List<Integer> storedMemberNumbers() {
    return jdbcClient
        .sql("SELECT member_number FROM member WHERE user_id = :userId")
        .param("userId", user.getId())
        .query(Integer.class)
        .list();
  }
}
