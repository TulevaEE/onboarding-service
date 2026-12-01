package ee.tuleva.onboarding.savings.fund.gift;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

import ee.tuleva.onboarding.party.ParentChildLinkService;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

@ExtendWith(MockitoExtension.class)
class GiftLinkServiceTest {

  private static final String PARENT = "38888888888";
  private static final String CHILD = "61001010000";
  private static final Instant NOW = Instant.parse("2026-09-16T10:00:00Z");
  private static final LocalDate TODAY = LocalDate.of(2026, 9, 16);

  @Mock GiftLinkRepository giftLinks;
  @Mock ParentChildLinkService parentChildLinks;
  @Mock TransactionTemplate transactionTemplate;

  GiftLinkService service;

  @BeforeEach
  void setUp() {
    service =
        new GiftLinkService(
            giftLinks, parentChildLinks, Clock.fixed(NOW, ZoneOffset.UTC), transactionTemplate);
  }

  @Test
  void aStrangerCannotMintALinkForSomebodyElsesChild() {
    given(parentChildLinks.isActiveRepresentation(PARENT, CHILD)).willReturn(false);

    assertThatThrownBy(() -> service.openLinkFor(PARENT, CHILD))
        .isInstanceOf(NotAllowedToGiftForException.class);

    verify(giftLinks, never()).saveAndFlush(any());
  }

  @Test
  void askingTwiceHandsBackTheSameLink() {
    var existing = aLink("EXISTINGTOKEN");
    given(parentChildLinks.isActiveRepresentation(PARENT, CHILD)).willReturn(true);
    given(giftLinks.findByRecipientPersonalCodeAndClosedAtIsNull(CHILD))
        .willReturn(Optional.of(existing));

    assertThat(service.openLinkFor(PARENT, CHILD)).isSameAs(existing);

    // Two live links for one child would mean a grandparent could be holding the abandoned one.
    verify(giftLinks, never()).saveAndFlush(any());
  }

  @Test
  void theFirstAskMintsALinkNobodyCouldGuess() {
    given(parentChildLinks.isActiveRepresentation(PARENT, CHILD)).willReturn(true);
    given(giftLinks.findByRecipientPersonalCodeAndClosedAtIsNull(CHILD))
        .willReturn(Optional.empty());
    given(giftLinks.saveAndFlush(any())).willAnswer(saved -> saved.getArgument(0));
    givenTransactionsRunInline();

    var minted = service.openLinkFor(PARENT, CHILD);

    assertThat(minted.getRecipientPersonalCode()).isEqualTo(CHILD);
    assertThat(minted.getCreatedByPersonalCode()).isEqualTo(PARENT);
    assertThat(minted.getCreatedAt()).isEqualTo(NOW);
    assertThat(minted.isOpen()).isTrue();
    // 128 bits over a 32 character alphabet: long enough that polling for one is hopeless.
    assertThat(minted.getToken()).hasSizeGreaterThanOrEqualTo(25).matches("[0-9A-HJKMNP-TV-Z]+");
  }

  // Replacing a link is covered by GiftLinkServiceDatabaseTest instead: against mocks it passed
  // while the real unique constraint rejected it.

  @Test
  void aLinkThatIsAlreadyClosedCannotBeReplacedAgain() {
    var closed = aLink("CLOSEDTOKEN");
    given(giftLinks.findByIdAndClosedAtIsNull(closed.getId())).willReturn(Optional.empty());

    assertThatThrownBy(() -> service.replaceLink(PARENT, closed.getId()))
        .isInstanceOf(NoSuchElementException.class);

    verify(giftLinks, never()).saveAndFlush(any());
  }

  @Test
  void aParentWhoLostRepresentationCannotReplaceTheLinkTheyOnceMade() {
    var existing = aLink("OLDTOKEN");
    given(giftLinks.findByIdAndClosedAtIsNull(existing.getId())).willReturn(Optional.of(existing));
    given(parentChildLinks.isActiveRepresentation(PARENT, CHILD)).willReturn(false);

    assertThatThrownBy(() -> service.replaceLink(PARENT, existing.getId()))
        .isInstanceOf(NotAllowedToGiftForException.class);
  }

  @Test
  void aClosedLinkAndAnUnknownTokenFailTheSameWay() {
    given(giftLinks.findByTokenAndClosedAtIsNull("ANYTHING")).willReturn(Optional.empty());

    assertThatThrownBy(() -> service.findOpenLink("ANYTHING"))
        .isInstanceOf(NoSuchElementException.class)
        // The message must not say which of the two it was.
        .hasMessage("No such gift link");
  }

  @Test
  void anOpenLinkTakesNoGiftsOnceTheRecipientHasFullLegalCapacity() {
    var link = aLink("GROWNUPTOKEN");
    given(giftLinks.findByTokenAndClosedAtIsNull("GROWNUPTOKEN")).willReturn(Optional.of(link));
    given(parentChildLinks.hasRestrictedLegalCapacity(CHILD, TODAY)).willReturn(false);

    assertThatThrownBy(() -> service.findOpenLink("GROWNUPTOKEN"))
        .isInstanceOf(RecipientHasFullLegalCapacityException.class);
  }

  @Test
  void anOpenLinkTakesGiftsWhileTheRecipientHasRestrictedLegalCapacity() {
    var link = aLink("MINORTOKEN");
    given(giftLinks.findByTokenAndClosedAtIsNull("MINORTOKEN")).willReturn(Optional.of(link));
    given(parentChildLinks.hasRestrictedLegalCapacity(CHILD, TODAY)).willReturn(true);

    assertThat(service.findOpenLink("MINORTOKEN")).isSameAs(link);
  }

  private void givenTransactionsRunInline() {
    given(transactionTemplate.execute(any()))
        .willAnswer(
            invocation ->
                ((TransactionCallback<?>) invocation.getArgument(0))
                    .doInTransaction(mock(TransactionStatus.class)));
  }

  private static GiftLink aLink(String token) {
    return GiftLink.builder()
        .id(UUID.randomUUID())
        .token(token)
        .recipientPersonalCode(CHILD)
        .createdByPersonalCode(PARENT)
        .createdAt(NOW)
        .build();
  }
}
