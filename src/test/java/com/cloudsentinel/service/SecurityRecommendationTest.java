package com.cloudsentinel.service;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class SecurityRecommendationTest {

    private final RecommendationEngine engine = new RecommendationEngine();

    @Test
    void mfaIsOnlyExpectedWithConsoleAccess() {
        assertEquals("Active", engine.getIamUserRecommendation(false, false, 10));
        assertEquals("Enable MFA - User Lacks Multi-Factor Authentication",
                engine.getIamUserRecommendation(false, true, 10));
    }

    @Test
    void kmsRotationIsOnlyFlaggedWhenKnownToBeOff() {
        assertEquals("Active", engine.getKmsRecommendation(null, "Enabled"));
        assertEquals("Rotate Key - Auto-Rotation Disabled", engine.getKmsRecommendation(false, "Enabled"));
    }

    @Test
    void cloudTrailCoverage() {
        assertNull(engine.getCloudTrailCoverageRecommendation(2, true));
        assertEquals("Missing - No CloudTrail Trail Configured", engine.getCloudTrailCoverageRecommendation(0, false));
        assertEquals("Enable Multi-Region Trail - No Logging Trail Covers All Regions",
                engine.getCloudTrailCoverageRecommendation(1, false));
        assertEquals("Enable Multi-Region Trail - No Logging Trail Covers All Regions",
                engine.getCloudTrailCoverageRecommendation(-1, false));
    }
}
