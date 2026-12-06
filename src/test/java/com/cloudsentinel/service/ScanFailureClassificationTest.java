package com.cloudsentinel.service;

import com.cloudsentinel.service.scanner.ScanFailures;
import org.junit.jupiter.api.Test;

import java.net.UnknownHostException;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScanFailureClassificationTest {

    private static String classify(Exception e) {
        return ResourceAnalyzer.classifyReportedFailure("Lambda", "eu-west-1", e);
    }

    @Test
    void accessDeniedIsReportedWithScannerAndRegion() {
        String reason = classify(new RuntimeException(
                "User: arn:aws:iam::123456789012:user/x is not authorized to perform: lambda:ListFunctions"));
        assertTrue(reason.startsWith("ACCESS_DENIED: Lambda in eu-west-1 — "), reason);
        assertFalse(ResourceAnalyzer.isTransient(reason));
    }

    @Test
    void expiredCredentialsAbortTheScan() {
        assertTrue(classify(new RuntimeException("The security token included in the request is expired"))
                .startsWith("CREDENTIAL_ERROR:"));
    }

    @Test
    void regionOrServiceNotAvailableIsNotAFailure() {
        assertNull(classify(new RuntimeException("The security token included in the request is invalid")));
        assertNull(classify(new RuntimeException("wrapped", new UnknownHostException("lightsail.eu-north-1.amazonaws.com"))));
        assertNull(classify(new RuntimeException("OptInRequired: You are not subscribed to this service")));
    }

    @Test
    void throttlingIsTransientRegardlessOfCase() {
        assertTrue(ResourceAnalyzer.isTransient(classify(new RuntimeException("Throttling: Rate exceeded"))));
        assertTrue(ResourceAnalyzer.isTransient(classify(new RuntimeException("ThrottlingException"))));
        assertTrue(ResourceAnalyzer.isTransient("TIMEOUT: Ec2 in us-east-1 — timed out after 60s"));
    }

    @Test
    void otherErrorsKeepScannerAndRegion() {
        assertEquals("Lambda in eu-west-1 — boom", classify(new RuntimeException("boom")));
    }

    @Test
    void scanFailuresAreScopedToBeginEnd() {
        ScanFailures.record(new RuntimeException("ignored outside a scan"));
        assertEquals(List.of(), ScanFailures.end());

        ScanFailures.begin();
        var failure = new RuntimeException("x");
        ScanFailures.record(failure);
        assertEquals(List.of(failure), ScanFailures.end());
        assertEquals(List.of(), ScanFailures.end());
    }
}
