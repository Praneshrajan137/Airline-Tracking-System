package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.util.List;

/** Single evidence-backed factual statement in a grounded disruption brief. */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class ClaimItem implements Serializable {
    private static final long serialVersionUID = 1L;

    @JsonProperty("statement")
    private String statement;

    /** STATUS, WEATHER, NAS, RIGHTS, or NEXT_STEP. */
    @JsonProperty("category")
    private String category;

    @JsonProperty("citations")
    private List<String> citations;
}
