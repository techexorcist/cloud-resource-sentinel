package com.cloudsentinel.service.scanner;

import com.cloudsentinel.config.ReadOnlyAwsClientFactory;
import com.cloudsentinel.dto.ResourceDto;
import com.cloudsentinel.service.RecommendationEngine;
import java.util.List;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.services.cloudtrail.CloudTrailClient;
import software.amazon.awssdk.services.cloudtrail.model.DescribeTrailsResponse;
import software.amazon.awssdk.services.cloudtrail.model.GetTrailStatusRequest;
import software.amazon.awssdk.services.cloudtrail.model.GetTrailStatusResponse;
import software.amazon.awssdk.services.cloudtrail.model.ListTrailsRequest;
import software.amazon.awssdk.services.cloudtrail.model.Trail;
import software.amazon.awssdk.services.cloudtrail.model.TrailInfo;
import software.amazon.awssdk.services.cloudtrail.paginators.ListTrailsIterable;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

class CloudTrailScannerTest {

    private static final String ARN = "arn:aws:cloudtrail:us-east-1:123456789012:trail/main";

    private List<ResourceDto> scan(List<Trail> trails, boolean logging) {
        try (var factory = mockStatic(ReadOnlyAwsClientFactory.class)) {
            var ct = mock(CloudTrailClient.class);
            factory.when(() -> ReadOnlyAwsClientFactory.build(any(), any(), any())).thenReturn(ct);

            when(ct.describeTrails()).thenReturn(DescribeTrailsResponse.builder().trailList(trails).build());
            when(ct.getTrailStatus(any(GetTrailStatusRequest.class)))
                    .thenReturn(GetTrailStatusResponse.builder().isLogging(logging).build());
            var listed = mock(ListTrailsIterable.class);
            when(ct.listTrailsPaginator(any(ListTrailsRequest.class))).thenReturn(listed);
            List<TrailInfo> infos = trails.stream()
                    .map(t -> TrailInfo.builder().trailARN(t.trailARN()).homeRegion("us-east-1").build()).toList();
            when(listed.trails()).thenReturn(infos::iterator);

            return new CloudTrailScanner(new RecommendationEngine()).scan(null, "us-east-1");
        }
    }

    private static Trail trail(boolean multiRegion) {
        return Trail.builder().name("main").trailARN(ARN).homeRegion("us-east-1").isMultiRegionTrail(multiRegion).build();
    }

    @Test
    void accountWithoutTrailsGetsAFinding() {
        List<ResourceDto> results = scan(List.of(), true);

        assertEquals(1, results.size());
        assertEquals("Missing - No CloudTrail Trail Configured", results.getFirst().getRecommendation());
    }

    @Test
    void singleRegionTrailAloneLeavesACoverageGap() {
        List<ResourceDto> results = scan(List.of(trail(false)), true);

        assertEquals(2, results.size());
        assertEquals("Active", results.get(0).getRecommendation());
        assertEquals("Enable Multi-Region Trail - No Logging Trail Covers All Regions", results.get(1).getRecommendation());
    }

    @Test
    void loggingMultiRegionTrailNeedsNothingMore() {
        List<ResourceDto> results = scan(List.of(trail(true)), true);

        assertEquals(1, results.size());
        assertEquals("Active", results.getFirst().getRecommendation());
    }

    @Test
    void multiRegionTrailThatIsNotLoggingDoesNotCount() {
        List<ResourceDto> results = scan(List.of(trail(true)), false);

        assertEquals(2, results.size());
        assertEquals("Enable Logging - CloudTrail Not Recording", results.get(0).getRecommendation());
    }
}
