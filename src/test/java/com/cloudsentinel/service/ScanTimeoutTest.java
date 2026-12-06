package com.cloudsentinel.service;

import com.cloudsentinel.config.ReadOnlyAwsClientFactory;
import com.cloudsentinel.dto.AnalysisRequest;
import com.cloudsentinel.dto.AnalysisResponse;
import com.cloudsentinel.dto.ResourceDto;
import com.cloudsentinel.service.scanner.ResourceScanner;
import com.cloudsentinel.service.scanner.ScanFailures;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.springframework.core.env.StandardEnvironment;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.services.sts.StsClient;
import software.amazon.awssdk.services.sts.model.GetCallerIdentityResponse;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.when;

/**
 * A scanner interrupted by the timeout behaves like a real one: it catches the interruption
 * and reports it. The timeout must still be counted once and retried.
 */
class ScanTimeoutTest {

    /** Blocks until interrupted on the first {@code hangs} calls, then returns one resource. */
    static class SlowScanner implements ResourceScanner {
        private final int hangs;
        final AtomicInteger calls = new AtomicInteger();

        SlowScanner(int hangs) {
            this.hangs = hangs;
        }

        @Override
        public List<ResourceDto> scan(AwsCredentialsProvider creds, String region) {
            if (calls.incrementAndGet() <= hangs) {
                try {
                    Thread.sleep(Duration.ofSeconds(30));
                } catch (InterruptedException e) {
                    ScanFailures.record(new RuntimeException("Unable to execute HTTP request: interrupted", e));
                }
                return List.of();
            }
            var dto = new ResourceDto();
            dto.setRegion(region);
            dto.setResourceType("EC2");
            dto.setResourceId("i-0123456789abcdef0");
            dto.setRecommendation("Active - Good Utilization");
            return List.of(dto);
        }
    }

    private AnalysisResponse scan(ResourceScanner scanner) {
        var analyzer = new ResourceAnalyzer(mock(AwsRegionService.class), mock(ReservationDetector.class),
                mock(ResourceCorrelationEngine.class), List.of(scanner), new StandardEnvironment());
        analyzer.setScanTimeout(Duration.ofMillis(200));
        var request = new AnalysisRequest(null, "test-profile", List.of("us-east-1"), false, null, null, "FULL");

        try (var factory = mockStatic(ReadOnlyAwsClientFactory.class)) {
            var sts = mock(StsClient.class);
            when(sts.getCallerIdentity()).thenReturn(GetCallerIdentityResponse.builder()
                    .account("123456789012").arn("arn:aws:iam::123456789012:user/test").build());
            factory.when(() -> ReadOnlyAwsClientFactory.build(any(), any(), any())).thenReturn(sts);
            return analyzer.analyzeAllResources(request);
        }
    }

    @Test
    void timedOutScannerIsRetriedAndCountedOnce() {
        var scanner = new SlowScanner(1);

        AnalysisResponse response = scan(scanner);

        assertEquals(2, scanner.calls.get());
        assertEquals(1, response.getTotalResources());
        assertEquals(1, response.getScannerSuccessCount());
        assertEquals(0, response.getScannerFailureCount());
        assertNull(response.getScannerErrors());
    }

    @Test
    void scannerThatAlwaysTimesOutIsOneFailureAfterThreeAttempts() {
        var scanner = new SlowScanner(Integer.MAX_VALUE);

        AnalysisResponse response = scan(scanner);

        assertEquals(3, scanner.calls.get());
        assertEquals(0, response.getScannerSuccessCount());
        assertEquals(1, response.getScannerFailureCount());
        assertEquals(1, response.getScannerErrors().size());
        String error = response.getScannerErrors().getFirst();
        assertTrue(error.startsWith("TIMEOUT: Slow in us-east-1"), error);
        assertTrue(error.endsWith("(failed after 3 attempts)"), error);
    }
}
