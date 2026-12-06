package com.cloudsentinel.service;

import com.cloudsentinel.dto.ResourceDto;
import org.junit.jupiter.api.Test;

import static com.cloudsentinel.service.RecommendationEngine.METRICS_UNAVAILABLE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MetricsUnavailableTest {

    private final RecommendationEngine engine = new RecommendationEngine();
    private static final double NO_DATA = Double.NaN;

    @Test
    void failedMetricLookupIsNeverReportedAsIdle() {
        assertEquals(METRICS_UNAVAILABLE, engine.getRecommendation(NO_DATA, "running"));
        assertEquals(METRICS_UNAVAILABLE, engine.getAuroraRecommendation(NO_DATA, "available"));
        assertEquals(METRICS_UNAVAILABLE, engine.getRedshiftRecommendation(NO_DATA, "available"));
        assertEquals(METRICS_UNAVAILABLE, engine.getNatGatewayRecommendation(NO_DATA));
        assertEquals(METRICS_UNAVAILABLE, engine.getDynamoDbRecommendation(NO_DATA, 5));
        assertEquals(METRICS_UNAVAILABLE, engine.getSqsRecommendation(NO_DATA));
        assertEquals(METRICS_UNAVAILABLE, engine.getSnsRecommendation(0, NO_DATA));
        assertEquals(METRICS_UNAVAILABLE, engine.getLambdaRecommendation(NO_DATA, 0));
        assertEquals(METRICS_UNAVAILABLE, engine.getApiGatewayRecommendation(NO_DATA));
        assertEquals(METRICS_UNAVAILABLE, engine.getStepFunctionsRecommendation(NO_DATA));
        assertEquals(METRICS_UNAVAILABLE, engine.getKinesisRecommendation("ACTIVE", NO_DATA));
    }

    @Test
    void stoppedInstanceIsStillReportedWithoutMetrics() {
        assertEquals("Consider Terminating - Stopped", engine.getRecommendation(NO_DATA, "stopped"));
    }

    @Test
    void metricsUnavailableIsNotActionable() {
        var dto = new ResourceDto();
        dto.setRecommendation(METRICS_UNAVAILABLE);
        assertFalse(ResourceAnalyzer.isActionable(dto));
    }

    @Test
    void dtoNeverStoresNaN() {
        var dto = new ResourceDto();
        dto.setMonthlyCostUsd(NO_DATA);
        dto.setCpuUtilizationAvg(NO_DATA);
        assertEquals(0.0, dto.getMonthlyCostUsd());
        assertEquals(0.0, dto.getCpuUtilizationAvg());
    }
}
