package ee.tuleva.onboarding.auth

import ee.tuleva.onboarding.user.User
import ee.tuleva.onboarding.user.member.Member

import java.time.Instant

import static ee.tuleva.onboarding.user.User.UserBuilder
import static ee.tuleva.onboarding.user.User.builder

class UserFixture {

    static UserBuilder sampleUser() {
        return sampleUserNonMember().member(sampleMember)
    }

    static UserBuilder sampleUserNonMember() {
        return builder()
                .id(999)
                .firstName("Jordan")
                .lastName("Valdma")
                .personalCode("38812121215")
                .email("jordan@example.com")
                .phoneNumber("5555555")
                .createdDate(Instant.parse("2017-01-31T10:06:01Z"))
                .updatedDate(Instant.parse("2017-01-31T10:06:01Z"))
                .active(true)
                .member(null)
    }

    static Member sampleMember = Member.builder()
            .id(1)
            .user(sampleUserNonMember().build())
            .createdDate(Instant.parse("2017-01-31T10:06:01Z"))
            .memberNumber(1234567)
            .build()

    static User sampleUser = sampleUser().build()

    static UserBuilder simpleUser() {
        builder()
            .personalCode("38501010002")
            .email("erko@risthein.ee")
    }

}
