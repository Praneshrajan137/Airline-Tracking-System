package com.airlinetracker.llmsummary.controller;

import com.airlinetracker.contracts.DisruptionTelemetryEvent;
import com.airlinetracker.contracts.EvidenceReceipt;
import com.airlinetracker.contracts.FlightData;
import com.airlinetracker.contracts.ProvenanceVerificationResult;
import com.airlinetracker.contracts.RuleEvaluation;
import com.airlinetracker.llmsummary.service.CanonicalJsonHasher;
import com.airlinetracker.llmsummary.service.EvidenceSigner;
import com.airlinetracker.llmsummary.service.NasArchiveService;
import com.airlinetracker.llmsummary.service.SummaryService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.List;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@WebMvcTest(ProvenanceController.class)
class ProvenanceControllerTest {

    @Autowired
    private MockMvc mockMvc;

    @MockitoBean
    private EvidenceSigner evidenceSigner;

    @MockitoBean
    private CanonicalJsonHasher hasher;

    @MockitoBean
    private SummaryService summaryService;

    @MockitoBean
    private NasArchiveService nasArchiveService;

    @Test
    void exposesPublicKeyVerifiesReceiptsAndExecutesDirectAudit() throws Exception {
        when(evidenceSigner.getSignerKeyId()).thenReturn("ed25519-test123");
        when(evidenceSigner.getPublicKeyPem()).thenReturn("-----BEGIN PUBLIC KEY-----\nTEST\n-----END PUBLIC KEY-----");

        mockMvc.perform(get("/api/v1/provenance/public-key"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.algorithm").value("Ed25519"))
                .andExpect(jsonPath("$.signer_key_id").value("ed25519-test123"));

        when(evidenceSigner.verifyReceipt(any(), any())).thenReturn(ProvenanceVerificationResult.builder()
                .valid(true).sha256Matches(true).signatureValid(true).diagnostic("Verified").build());

        mockMvc.perform(post("/api/v1/provenance/verify")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"ident\":\"DAL777\",\"fa_flight_id\":\"DAL777-1\",\"evidence_hash\":\"abc\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.valid").value(true))
                .andExpect(jsonPath("$.signature_valid").value(true));

        when(summaryService.processDirectAudit(any(DisruptionTelemetryEvent.class))).thenReturn(
                EvidenceReceipt.builder()
                        .ident("DAL777")
                        .faFlightId("DAL777-DIRECT-1")
                        .evidenceHash("b".repeat(64))
                        .ruleEvaluation(RuleEvaluation.builder().corroborationStatus("LOCAL_WX_CLEAR_NO_NAS").build())
                        .build());

        mockMvc.perform(post("/api/v1/audit/direct")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {
                                  "flight": {"fa_flight_id":"DAL777-DIRECT-1","ident":"DAL777","status":"Delayed","origin":"KLAX","destination":"KJFK"},
                                  "nas_programs": [],
                                  "event_created_at": "2026-12-18T10:00:00Z"
                                }
                                """))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ident").value("DAL777"))
                .andExpect(jsonPath("$.rule_evaluation.corroboration_status").value("LOCAL_WX_CLEAR_NO_NAS"));
    }
}
