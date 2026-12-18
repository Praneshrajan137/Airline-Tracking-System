package com.airlinetracker.contracts;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Global airport catalog derived from public-domain OurAirports data (8,818 commercial/towered airports).
 * Eliminates hardcoded coordinate maps and fixes ICAO <-> IATA <-> FAA LID resolution for AK/HI/PR/GU.
 */
public final class AirportCatalog {
    public record AirportInfo(
            String icao,
            String iata,
            String faaLid,
            String countryIso,
            double latitude,
            double longitude,
            String city,
            String name) {}

    private static final String RESOURCE_PATH = "/airports-compact.tsv";
    private static final Set<String> US_FAA_COUNTRIES = Set.of("US", "PR", "VI", "GU", "AS", "MP");
    private static final Set<String> EU_UK_EEA_CH_COUNTRIES = Set.of(
            "AT", "BE", "BG", "HR", "CY", "CZ", "DK", "EE", "FI", "FR",
            "DE", "GR", "HU", "IE", "IT", "LV", "LT", "LU", "MT", "NL",
            "PL", "PT", "RO", "SK", "SI", "ES", "SE", "GB", "NO", "IS", "CH");

    private static final Map<String, AirportInfo> BY_ICAO;
    private static final Map<String, AirportInfo> BY_IATA;
    private static final Map<String, AirportInfo> BY_US_FAA_LID;

    static {
        Map<String, AirportInfo> icaoMap = new HashMap<>(16_384);
        Map<String, AirportInfo> iataMap = new HashMap<>(8_192);
        Map<String, AirportInfo> lidMap = new HashMap<>(4_096);

        try (InputStream stream = AirportCatalog.class.getResourceAsStream(RESOURCE_PATH)) {
            if (stream != null) {
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        if (line.isBlank()) continue;
                        String[] cols = line.split("\t", -1);
                        if (cols.length < 8) continue;
                        String icao = cols[0].trim().toUpperCase(Locale.ROOT);
                        String iata = cols[1].trim().toUpperCase(Locale.ROOT);
                        String lid = cols[2].trim().toUpperCase(Locale.ROOT);
                        String country = cols[3].trim().toUpperCase(Locale.ROOT);
                        double lat = Double.parseDouble(cols[4]);
                        double lon = Double.parseDouble(cols[5]);
                        String city = cols[6].trim();
                        String name = cols[7].trim();

                        AirportInfo info = new AirportInfo(icao, iata, lid, country, lat, lon, city, name);
                        icaoMap.putIfAbsent(icao, info);
                        if (!iata.isEmpty()) {
                            iataMap.putIfAbsent(iata, info);
                        }
                        if (!lid.isEmpty() && US_FAA_COUNTRIES.contains(country)) {
                            lidMap.putIfAbsent(lid, info);
                        }
                    }
                }
            }
        } catch (IOException | NumberFormatException exception) {
            throw new ExceptionInInitializerError(exception);
        }

        BY_ICAO = Collections.unmodifiableMap(icaoMap);
        BY_IATA = Collections.unmodifiableMap(iataMap);
        BY_US_FAA_LID = Collections.unmodifiableMap(lidMap);
    }

    private AirportCatalog() {}

    public static Optional<AirportInfo> findByCode(String code) {
        if (code == null || code.isBlank()) return Optional.empty();
        String upper = code.trim().toUpperCase(Locale.ROOT);
        AirportInfo direct = BY_ICAO.get(upper);
        if (direct != null) return Optional.of(direct);
        AirportInfo byIata = BY_IATA.get(upper);
        if (byIata != null) return Optional.of(byIata);
        AirportInfo byLid = BY_US_FAA_LID.get(upper);
        if (byLid != null) return Optional.of(byLid);
        if (upper.length() == 3) {
            AirportInfo kPrefixed = BY_ICAO.get("K" + upper);
            if (kPrefixed != null) return Optional.of(kPrefixed);
        }
        return Optional.empty();
    }

    public static boolean isKnownIcao(String token) {
        if (token == null || token.length() != 4) return false;
        return BY_ICAO.containsKey(token.toUpperCase(Locale.ROOT));
    }

    public static boolean isKnownIata(String token) {
        if (token == null || token.length() != 3) return false;
        return BY_IATA.containsKey(token.toUpperCase(Locale.ROOT));
    }

    public static String toIcao(String code) {
        if (code == null || code.isBlank()) return null;
        String upper = code.trim().toUpperCase(Locale.ROOT);
        return findByCode(upper)
                .map(AirportInfo::icao)
                .orElseGet(() -> upper.length() == 3 ? "K" + upper : upper);
    }

    public static String toFaaLid(String code) {
        if (code == null || code.isBlank()) return "";
        String upper = code.trim().toUpperCase(Locale.ROOT);
        Optional<AirportInfo> info = findByCode(upper);
        if (info.isPresent()) {
            AirportInfo found = info.get();
            if (!found.faaLid().isEmpty()) return found.faaLid();
            if (!found.iata().isEmpty() && US_FAA_COUNTRIES.contains(found.countryIso())) {
                return found.iata();
            }
        }
        if (upper.length() == 4 && upper.startsWith("K")) {
            return upper.substring(1);
        }
        return upper;
    }

    public static boolean isUsFaaCovered(String code) {
        if (code == null || code.isBlank()) return false;
        String upper = code.trim().toUpperCase(Locale.ROOT);
        Optional<AirportInfo> info = findByCode(upper);
        if (info.isPresent()) {
            return US_FAA_COUNTRIES.contains(info.get().countryIso());
        }
        return upper.length() == 4 && (upper.startsWith("K") || upper.startsWith("PH")
                || upper.startsWith("PA") || upper.startsWith("TJ") || upper.startsWith("PG"));
    }

    public static boolean isEuUkEea(String code) {
        if (code == null || code.isBlank()) return false;
        Optional<AirportInfo> info = findByCode(code);
        return info.isPresent() && EU_UK_EEA_CH_COUNTRIES.contains(info.get().countryIso());
    }

    public static Double distanceKm(String originCode, String destCode) {
        Optional<AirportInfo> o = findByCode(originCode);
        Optional<AirportInfo> d = findByCode(destCode);
        if (o.isEmpty() || d.isEmpty()) return null;
        double lat1 = Math.toRadians(o.get().latitude());
        double lat2 = Math.toRadians(d.get().latitude());
        double dLat = lat2 - lat1;
        double dLon = Math.toRadians(d.get().longitude() - o.get().longitude());
        double h = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(lat1) * Math.cos(lat2) * Math.sin(dLon / 2) * Math.sin(dLon / 2);
        return 2.0 * 6371.0 * Math.asin(Math.sqrt(h));
    }

    public static int size() {
        return BY_ICAO.size();
    }
}
