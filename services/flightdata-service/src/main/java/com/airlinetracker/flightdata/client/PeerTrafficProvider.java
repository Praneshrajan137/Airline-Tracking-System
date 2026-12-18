package com.airlinetracker.flightdata.client;

import com.airlinetracker.contracts.PeerTrafficCohort;

import java.time.Instant;

/**
 * Provider boundary for license-clean ADS-B peer airport traffic cohorts
 * (e.g., adsb.lol ODbL 1.0, or written-license-attested OpenSky).
 */
public interface PeerTrafficProvider {
    PeerTrafficCohort fetchPeerCohort(
            String ident,
            String originCode,
            String destCode,
            Instant scheduledOut,
            Instant actualOut,
            Instant scheduledIn,
            Instant actualIn);
}
