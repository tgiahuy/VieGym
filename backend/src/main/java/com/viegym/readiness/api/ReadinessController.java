package com.viegym.readiness.api;

import com.viegym.common.api.ApiResponse;
import com.viegym.readiness.application.ReadinessService;
import jakarta.validation.Valid;
import java.time.LocalDate;
import java.util.List;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/readiness-checkins")
public class ReadinessController {
    private final ReadinessService readiness;

    public ReadinessController(ReadinessService readiness) {
        this.readiness = readiness;
    }

    @PutMapping("/{checkinDate}")
    public ResponseEntity<ApiResponse<ReadinessUpsertResponse>> upsert(
            @PathVariable @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate checkinDate,
            @Valid @RequestBody UpsertReadinessCheckinRequest request,
            @AuthenticationPrincipal Jwt jwt) {
        ReadinessUpsertResponse result =
                readiness.upsert(Long.parseLong(jwt.getSubject()), checkinDate, request);
        return ResponseEntity.status(result.created() ? HttpStatus.CREATED : HttpStatus.OK)
                .body(ApiResponse.success(result));
    }

    @GetMapping("/today")
    public ApiResponse<ReadinessCheckinResponse> today(@AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.success(readiness.today(Long.parseLong(jwt.getSubject())));
    }

    @GetMapping
    public ApiResponse<List<ReadinessCheckinResponse>> list(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
                    LocalDate to,
            @AuthenticationPrincipal Jwt jwt) {
        return ApiResponse.success(readiness.list(Long.parseLong(jwt.getSubject()), from, to));
    }
}
