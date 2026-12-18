package com.airlinetracker.contracts;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.io.Serializable;
import java.time.Instant;

/**
 * Direct open-telemetry disruption audit request requiring zero FlightAware API keys.
 * Supports verifying past/present airline excuses against live/archived NOAA METAR + FAA NAS feeds.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
@JsonIgnoreProperties(ignoreUnknown = true)
public class DirectAuditRequest implements Serializable {
    private static final long serialVersionUID = 1L;

    @NotBlank
    @Pattern(regexp = "^[A-Za-z]{2,3}\\d{1,4}$", message = "ident must be 2-3 letters followed by 1-4 digits")
    @JsonProperty("ident")
    private String ident;

    @NotBlank
    @Size(min = 3, max = 4)
    @JsonProperty("origin")
    private String origin;

    @NotBlank
    @Size(min = 3, max = 4)
    @JsonProperty("destination")
    private String destination;

    @JsonProperty("scheduled_out")
    private Instant scheduledOut;

    @JsonProperty("actual_out")
    private Instant actualOut;

    @JsonProperty("scheduled_in")
    private Instant scheduledIn;

    @JsonProperty("actual_in")
    private Instant actualIn;

    @JsonProperty("status")
    private String status;

    @Size(max = 2000)
    @JsonProperty("airline_notice")
    private String airlineNotice;
}
