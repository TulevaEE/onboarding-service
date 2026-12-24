package ee.tuleva.onboarding.party.admin;

import ee.tuleva.onboarding.personalcode.ValidPersonalCode;

record RegisterPersonLookupRequest(
    @ValidPersonalCode String requesterPersonalCode, @ValidPersonalCode String personalCode) {}
