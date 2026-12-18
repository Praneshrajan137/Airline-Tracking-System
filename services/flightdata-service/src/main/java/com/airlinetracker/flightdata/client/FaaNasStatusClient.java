package com.airlinetracker.flightdata.client;

import com.airlinetracker.contracts.AirportCatalog;
import com.airlinetracker.contracts.NasDelayProgram;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.reactive.function.client.WebClient;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Fetches live US FAA National Airspace System status XML (Ground Stops, Ground Delay Programs,
 * Airport Closures, and Arrival/Departure delays) with XXE disabled, 5-minute caching,
 * non-contiguous FAA LID resolution via AirportCatalog, and standing GA/military NOTAM classification.
 */
@Slf4j
@Component
public class FaaNasStatusClient {
    private static final String SOURCE_NAME = "FAA NAS Status";
    private static final Duration TIMEOUT = Duration.ofSeconds(4);
    private static final Duration CACHE_TTL = Duration.ofMinutes(5);
    private static final Pattern HOURS_PATTERN = Pattern.compile("(\\d+)\\s+hour");
    private static final Pattern MINUTES_PATTERN = Pattern.compile("(\\d+)\\s+minute");

    private static final List<String> NON_COMMERCIAL_NOTAM_MARKERS = List.of(
            "NON SKED", "NON-SKED", "TRANSIENT GA", "GA ACFT", "VTOL", "V-22", "F-35",
            "MILITARY", "GLIDER", "ULTRALIGHT", "SEAPLANE", "DIVERSION AIR CARRIER",
            "EXC PPR", "24HR PPR", "24 HR PPR");

    public record NasQueryResult(List<NasDelayProgram> matchingPrograms, String coverageStatus) {}

    public record RawNasSnapshot(List<NasDelayProgram> allPrograms, String rawXmlSha256, Instant fetchedAt) {}

    private record CachedNasSnapshot(RawNasSnapshot snapshot, Instant expiresAt) {}

    private final WebClient webClient;
    private final boolean demoMode;
    private final AtomicReference<CachedNasSnapshot> cachedSnapshot = new AtomicReference<>();

    @Autowired
    public FaaNasStatusClient(
            @Value("${faanas.base-url:https://nasstatus.faa.gov/api}") String baseUrl,
            @Value("${demo.enabled:false}") boolean demoMode) {
        this(WebClient.builder().baseUrl(baseUrl).build(), demoMode);
    }

    public FaaNasStatusClient(WebClient webClient, boolean demoMode) {
        this.webClient = webClient;
        this.demoMode = demoMode;
    }

    public NasQueryResult checkAirports(String ident, String originCode, String destCode) {
        boolean originUs = isUsFaaCoveredAirport(originCode);
        boolean destUs = isUsFaaCoveredAirport(destCode);
        if (!originUs && !destUs) {
            return new NasQueryResult(List.of(), "NON_US_NO_FAA_FEED");
        }

        if (demoMode) {
            return DemoTelemetryFixtures.nasFor(ident, originCode, destCode, originUs && destUs);
        }

        Optional<RawNasSnapshot> snapshotOpt = fetchSnapshot();
        if (snapshotOpt.isEmpty()) {
            return new NasQueryResult(List.of(), "FAA_FEED_UNAVAILABLE");
        }

        Set<String> targetCodes = Set.of(toFaaLid(originCode), toFaaLid(destCode));
        List<NasDelayProgram> matching = snapshotOpt.get().allPrograms().stream()
                .filter(program -> program.getAirportCode() != null
                        && targetCodes.contains(program.getAirportCode().toUpperCase(Locale.ROOT)))
                .toList();
        String coverage = (originUs && destUs) ? "US_FAA_COVERED" : "NON_US_NO_FAA_FEED";
        return new NasQueryResult(matching, coverage);
    }

    public Optional<RawNasSnapshot> fetchSnapshot() {
        if (demoMode) {
            return Optional.empty();
        }
        Instant now = Instant.now().truncatedTo(ChronoUnit.MILLIS);
        CachedNasSnapshot cached = cachedSnapshot.get();
        if (cached != null && now.isBefore(cached.expiresAt())) {
            return Optional.of(cached.snapshot());
        }

        try {
            String xml = webClient.get()
                    .uri("/airport-status-information")
                    .retrieve()
                    .bodyToMono(String.class)
                    .timeout(TIMEOUT)
                    .block();
            List<NasDelayProgram> all = parseXml(xml, now);
            RawNasSnapshot snapshot = new RawNasSnapshot(all, sha256Hex(xml == null ? "" : xml), now);
            cachedSnapshot.set(new CachedNasSnapshot(snapshot, now.plus(CACHE_TTL)));
            return Optional.of(snapshot);
        } catch (Exception exception) {
            log.warn("FAA NAS status fetch failed ({})", exception.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    List<NasDelayProgram> parseXml(String xml, Instant checkedAt) throws Exception {
        List<NasDelayProgram> programs = new ArrayList<>();
        if (xml == null || xml.isBlank()) return programs;

        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
        factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        factory.setXIncludeAware(false);
        factory.setExpandEntityReferences(false);

        Document doc = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml)));
        addGroundDelays(doc, programs, checkedAt);
        addGroundStops(doc, programs, checkedAt);
        addClosures(doc, programs, checkedAt);
        addArrivalDepartureDelays(doc, programs, checkedAt);
        return programs;
    }

    private static void addGroundDelays(Document doc, List<NasDelayProgram> out, Instant checkedAt) {
        NodeList nodes = doc.getElementsByTagName("Ground_Delay");
        for (int i = 0; i < nodes.getLength(); i++) {
            Element el = (Element) nodes.item(i);
            String arpt = text(el, "ARPT");
            if (arpt == null) continue;
            out.add(NasDelayProgram.builder()
                    .airportCode(arpt)
                    .programType("GROUND_DELAY")
                    .reason(text(el, "Reason"))
                    .avgDelayMinutes(parseDurationMinutes(text(el, "Avg")))
                    .maxDelayMinutes(parseDurationMinutes(text(el, "Max")))
                    .source(SOURCE_NAME)
                    .checkedAt(checkedAt)
                    .commercialImpact(true)
                    .classification("COMMERCIAL_GROUND_DELAY")
                    .build());
        }
    }

    private static void addGroundStops(Document doc, List<NasDelayProgram> out, Instant checkedAt) {
        NodeList lists = doc.getElementsByTagName("Ground_Stop_List");
        for (int l = 0; l < lists.getLength(); l++) {
            Element listEl = (Element) lists.item(l);
            extractGroundStopElements(listEl, "Program", out, checkedAt);
            extractGroundStopElements(listEl, "Ground_Stop", out, checkedAt);
        }
    }

    private static void extractGroundStopElements(
            Element listEl, String tagName, List<NasDelayProgram> out, Instant checkedAt) {
        NodeList programs = listEl.getElementsByTagName(tagName);
        for (int i = 0; i < programs.getLength(); i++) {
            Element el = (Element) programs.item(i);
            String arpt = text(el, "ARPT");
            if (arpt == null) continue;
            String end = text(el, "End_Time");
            if (end == null) end = text(el, "End");
            out.add(NasDelayProgram.builder()
                    .airportCode(arpt)
                    .programType("GROUND_STOP")
                    .reason(text(el, "Reason"))
                    .effectiveWindow(end)
                    .source(SOURCE_NAME)
                    .checkedAt(checkedAt)
                    .commercialImpact(true)
                    .classification("COMMERCIAL_GROUND_STOP")
                    .build());
        }
    }

    private static void addClosures(Document doc, List<NasDelayProgram> out, Instant checkedAt) {
        NodeList lists = doc.getElementsByTagName("Airport_Closure_List");
        for (int l = 0; l < lists.getLength(); l++) {
            Element listEl = (Element) lists.item(l);
            NodeList airports = listEl.getElementsByTagName("Airport");
            for (int i = 0; i < airports.getLength(); i++) {
                Element el = (Element) airports.item(i);
                String arpt = text(el, "ARPT");
                if (arpt == null) continue;
                String reason = text(el, "Reason");
                String start = text(el, "Start");
                String reopen = text(el, "Reopen");
                boolean commercial = isCommercialClosure(reason);
                out.add(NasDelayProgram.builder()
                        .airportCode(arpt)
                        .programType("AIRPORT_CLOSURE")
                        .reason(reason)
                        .effectiveWindow(start != null && reopen != null ? start + " to " + reopen : reopen)
                        .source(SOURCE_NAME)
                        .checkedAt(checkedAt)
                        .commercialImpact(commercial)
                        .classification(commercial ? "COMMERCIAL_CLOSURE" : "NON_COMMERCIAL_NOTAM")
                        .build());
            }
        }
    }

    static boolean isCommercialClosure(String reason) {
        if (reason == null || reason.isBlank()) return true;
        String upper = reason.toUpperCase(Locale.ROOT);
        for (String marker : NON_COMMERCIAL_NOTAM_MARKERS) {
            if (upper.contains(marker)) {
                return false;
            }
        }
        return true;
    }

    private static void addArrivalDepartureDelays(Document doc, List<NasDelayProgram> out, Instant checkedAt) {
        NodeList lists = doc.getElementsByTagName("Arrival_Departure_Delay_List");
        for (int l = 0; l < lists.getLength(); l++) {
            Element listEl = (Element) lists.item(l);
            NodeList delays = listEl.getElementsByTagName("Delay");
            for (int i = 0; i < delays.getLength(); i++) {
                Element el = (Element) delays.item(i);
                String arpt = text(el, "ARPT");
                if (arpt == null) continue;
                out.add(NasDelayProgram.builder()
                        .airportCode(arpt)
                        .programType("ARRIVAL_DEPARTURE_DELAY")
                        .reason(text(el, "Reason"))
                        .maxDelayMinutes(parseDurationMinutes(text(el, "Max")))
                        .source(SOURCE_NAME)
                        .checkedAt(checkedAt)
                        .commercialImpact(true)
                        .classification("COMMERCIAL_ARR_DEP_DELAY")
                        .build());
            }
        }
    }

    static Integer parseDurationMinutes(String text) {
        if (text == null || text.isBlank()) return null;
        String lower = text.toLowerCase(Locale.ROOT);
        int total = 0;
        boolean matched = false;
        Matcher h = HOURS_PATTERN.matcher(lower);
        if (h.find()) {
            total += Integer.parseInt(h.group(1)) * 60;
            matched = true;
        }
        Matcher m = MINUTES_PATTERN.matcher(lower);
        if (m.find()) {
            total += Integer.parseInt(m.group(1));
            matched = true;
        }
        return matched ? total : null;
    }

    public static boolean isUsFaaCoveredAirport(String code) {
        return AirportCatalog.isUsFaaCovered(code);
    }

    static String toFaaLid(String code) {
        return AirportCatalog.toFaaLid(code);
    }

    private static String text(Element parent, String tag) {
        NodeList nodes = parent.getElementsByTagName(tag);
        if (nodes.getLength() == 0) return null;
        String val = nodes.item(0).getTextContent();
        return val == null || val.isBlank() ? null : val.trim();
    }

    private static String sha256Hex(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ignored) {
            return "";
        }
    }
}
