package com.airlinetracker.contracts;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class AirportCatalogTest {

    @Test
    void loadsGlobalCatalogAndResolvesIcaoIataAndNonContiguousFaaLids() {
        assertThat(AirportCatalog.size()).isGreaterThan(5_000);

        assertThat(AirportCatalog.toFaaLid("PHOG")).isEqualTo("OGG");
        assertThat(AirportCatalog.toFaaLid("PAFA")).isEqualTo("FAI");
        assertThat(AirportCatalog.toFaaLid("PAJN")).isEqualTo("JNU");
        assertThat(AirportCatalog.toFaaLid("TJSJ")).isEqualTo("SJU");
        assertThat(AirportCatalog.toFaaLid("PGUM")).isEqualTo("GUM");
        assertThat(AirportCatalog.toFaaLid("KJFK")).isEqualTo("JFK");

        assertThat(AirportCatalog.toIcao("SFO")).isEqualTo("KSFO");
        assertThat(AirportCatalog.toIcao("LHR")).isEqualTo("EGLL");
        assertThat(AirportCatalog.toIcao("ZRH")).isEqualTo("LSZH");

        assertThat(AirportCatalog.isUsFaaCovered("PHOG")).isTrue();
        assertThat(AirportCatalog.isUsFaaCovered("TJSJ")).isTrue();
        assertThat(AirportCatalog.isUsFaaCovered("EGLL")).isFalse();

        assertThat(AirportCatalog.isEuUkEea("EGLL")).isTrue();
        assertThat(AirportCatalog.isEuUkEea("LSZH")).isTrue();
        assertThat(AirportCatalog.isEuUkEea("EIDW")).isTrue();
        assertThat(AirportCatalog.isEuUkEea("KJFK")).isFalse();

        Double dubToJfk = AirportCatalog.distanceKm("EIDW", "KJFK");
        assertThat(dubToJfk).isNotNull().isBetween(5000.0, 5200.0);
        Double zrhToLhr = AirportCatalog.distanceKm("LSZH", "EGLL");
        assertThat(zrhToLhr).isNotNull().isBetween(750.0, 820.0);
    }
}
