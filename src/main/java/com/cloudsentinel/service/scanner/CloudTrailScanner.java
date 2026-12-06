package com.cloudsentinel.service.scanner;

import com.cloudsentinel.config.ReadOnlyAwsClientFactory;

import com.cloudsentinel.dto.FindingType;
import com.cloudsentinel.dto.ResourceDto;
import com.cloudsentinel.service.RecommendationEngine;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.cloudtrail.CloudTrailClient;
import software.amazon.awssdk.services.cloudtrail.model.DescribeTrailsRequest;
import software.amazon.awssdk.services.cloudtrail.model.GetTrailStatusRequest;
import software.amazon.awssdk.services.cloudtrail.model.GetTrailStatusResponse;
import software.amazon.awssdk.services.cloudtrail.model.ListTrailsRequest;
import software.amazon.awssdk.services.cloudtrail.model.Trail;
import software.amazon.awssdk.services.cloudtrail.model.TrailInfo;

/**
 * Scans AWS CloudTrail trails for disabled logging or missing multi-region coverage.
 *
 * <p>Checks whether each trail is actively logging and if it is multi-region.
 * Delegates to {@link RecommendationEngine#getCloudTrailRecommendation} for classification.
 * Runs as a global scanner.</p>
 */
@Component
public class CloudTrailScanner implements ResourceScanner {
    private static final Logger log = LoggerFactory.getLogger(CloudTrailScanner.class);
    private final RecommendationEngine engine;

    public CloudTrailScanner(RecommendationEngine engine) {
        this.engine = engine;
    }

    public boolean isGlobal() {
        return true;
    }

    public ResourceScanner.ScanCategory category() {
        return ResourceScanner.ScanCategory.SECURITY_GOVERNANCE;
    }

    @Override
    public FindingType findingType() {
        return FindingType.SECURITY;
    }

    /**
     * Scans CloudTrail trails globally.
     *
     * <p>Calls {@code describeTrails} and {@code getTrailStatus} per trail.
     * Builds DTOs inline since trail processing is straightforward.
     * Errors on individual trails are logged and skipped.</p>
     *
     * @param creds AWS credentials provider
     * @param region the AWS region to scan
     * @return list of discovered trails with recommendations
     */
    @Override
    public List<ResourceDto> scan(AwsCredentialsProvider creds, String region) {
        List<ResourceDto> results = new ArrayList<>();
        Coverage coverage = new Coverage();

        try (var ct = ReadOnlyAwsClientFactory.build(CloudTrailClient.builder(), creds, Region.of(region))) {
            // Trails homed in this region plus shadow copies of multi-region trails.
            Set<String> seen = new HashSet<>();
            for (Trail trail : ct.describeTrails().trailList()) {
                seen.add(trail.trailARN());
                addTrail(ct, trail, region, results, coverage);
            }

            // Single-region trails homed elsewhere are only visible from their home region.
            Map<String, List<String>> elsewhere = trailsHomedElsewhere(ct, seen);
            boolean fullList = elsewhere != null;
            if (fullList) {
                for (var entry : elsewhere.entrySet()) {
                    scanHomeRegion(creds, entry.getKey(), entry.getValue(), results, coverage);
                }
            }

            if (!coverage.incomplete) {
                String finding = engine.getCloudTrailCoverageRecommendation(
                        fullList ? results.size() : -1, coverage.multiRegionLogging);
                if (finding != null) {
                    results.add(coverageFinding(finding, region, results.size()));
                }
            }
        } catch (Exception e) {
            log.error("CloudTrail scan failed: {}", e.getMessage());
            ScanFailures.record(e);
        }

        return results;
    }

    private void scanHomeRegion(AwsCredentialsProvider creds, String homeRegion, List<String> trailArns,
                                List<ResourceDto> results, Coverage coverage) {
        try (var regional = ReadOnlyAwsClientFactory.build(CloudTrailClient.builder(), creds, Region.of(homeRegion))) {
            var request = DescribeTrailsRequest.builder().trailNameList(trailArns).includeShadowTrails(false).build();
            for (Trail trail : regional.describeTrails(request).trailList()) {
                addTrail(regional, trail, homeRegion, results, coverage);
            }
        } catch (Exception e) {
            coverage.incomplete = true;
            log.warn("Failed to read CloudTrail trails in {}: {}", homeRegion, e.getMessage());
        }
    }

    /** Returns {@code null} when the account-wide trail list cannot be read. */
    private Map<String, List<String>> trailsHomedElsewhere(CloudTrailClient ct, Set<String> seen) {
        Map<String, List<String>> byRegion = new LinkedHashMap<>();
        try {
            for (TrailInfo info : ct.listTrailsPaginator(ListTrailsRequest.builder().build()).trails()) {
                if (info.trailARN() != null && info.homeRegion() != null && !seen.contains(info.trailARN())) {
                    byRegion.computeIfAbsent(info.homeRegion(), k -> new ArrayList<>()).add(info.trailARN());
                }
            }
        } catch (Exception e) {
            log.debug("CloudTrail ListTrails unavailable, trails homed in other regions not checked: {}", e.getMessage());
            return null;
        }
        return byRegion;
    }

    private void addTrail(CloudTrailClient ct, Trail trail, String region, List<ResourceDto> results, Coverage coverage) {
        try {
            GetTrailStatusResponse status = ct.getTrailStatus((GetTrailStatusRequest) GetTrailStatusRequest.builder().name(trail.trailARN()).build());
            boolean isLogging = Boolean.TRUE.equals(status.isLogging());
            boolean isMultiRegion = Boolean.TRUE.equals(trail.isMultiRegionTrail());
            String recommendation = this.engine.getCloudTrailRecommendation(isLogging);
            String description = String.format("Logging: %s / Multi-region: %s / S3: %s", isLogging ? "on" : "off", isMultiRegion ? "yes" : "no", trail.s3BucketName() != null ? trail.s3BucketName() : "none");
            ResourceDto dto = new ResourceDto();
            dto.setRegion(trail.homeRegion() != null ? trail.homeRegion() : region);
            dto.setResourceType("CloudTrail");
            dto.setResourceId(trail.trailARN());
            dto.setResourceName(trail.name());
            dto.setInstanceType(description);
            dto.setState(isLogging ? "logging" : "disabled");
            dto.setMonthlyCostUsd(0.0);
            dto.setRecommendation(recommendation);
            results.add(dto);
            coverage.multiRegionLogging |= isLogging && isMultiRegion;
        } catch (Exception e) {
            coverage.incomplete = true;
            log.warn("Failed to process CloudTrail {}: {}", trail.name(), e.getMessage());
        }
    }

    private ResourceDto coverageFinding(String recommendation, String region, int trailCount) {
        ResourceDto dto = new ResourceDto();
        dto.setRegion(region);
        dto.setResourceType("CloudTrail");
        dto.setResourceId("cloudtrail-coverage");
        dto.setResourceName("Account trail coverage");
        dto.setInstanceType("Trails found: " + trailCount + " / none logging in all regions");
        dto.setState("missing");
        dto.setMonthlyCostUsd(0.0);
        dto.setRecommendation(recommendation);
        return dto;
    }

    private static final class Coverage {
        boolean multiRegionLogging;
        /** A trail could not be read, so absence of coverage cannot be concluded. */
        boolean incomplete;
    }
}
