package com.cloudsentinel.config;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.*;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Architecture guardrail test: ensures ALL AWS SDK client construction
 * goes through {@link ReadOnlyAwsClientFactory}.
 *
 * If this test fails, a developer has created an AWS client directly
 * (e.g. Ec2Client.builder()...build()) without the read-only interceptor.
 * Fix: use ReadOnlyAwsClientFactory.build(XxxClient.builder(), creds, region).
 */
class ReadOnlyGuardrailTest {

    private static final Path SOURCE_ROOT = Path.of("src/main/java/com/cloudsentinel");

    private static final Pattern WRAPPED_BUILDER = Pattern.compile(
            "ReadOnlyAwsClientFactory\\.build\\(\\s*(?:[\\w.]+\\.)?\\w+Client\\s*\\.\\s*builder\\s*\\(\\s*\\)");
    private static final Pattern DIRECT_CLIENT = Pattern.compile(
            "\\b\\w+Client\\s*\\.\\s*(?:builder|create)\\s*\\(\\s*\\)");

    /** Drops block comments and whole-line comments; trailing comments stay and are checked as code. */
    static String stripComments(String source) {
        return source.replaceAll("(?s)/\\*.*?\\*/", "")
                .replaceAll("(?m)^\\s*//.*$", "");
    }

    @Test
    void detectsBuildersTheFactoryDoesNotWrap() {
        String bypasses = """
                var a = Ec2Client.builder().build(); // https://example.com
                var b = S3Client.create();
                var c = RdsClient
                        .builder().build();
                var ok = ReadOnlyAwsClientFactory.build(
                        software.amazon.awssdk.services.sts.StsClient.builder(), region);
                // var commented = IamClient.builder();
                """;
        String unwrapped = WRAPPED_BUILDER.matcher(stripComments(bypasses)).replaceAll("");
        Matcher direct = DIRECT_CLIENT.matcher(unwrapped);
        List<String> found = new ArrayList<>();
        while (direct.find()) found.add(direct.group().replaceAll("\\s+", ""));
        assertEquals(List.of("Ec2Client.builder()", "S3Client.create()", "RdsClient.builder()"), found);
    }

    @Test
    void allAwsClientsMustUseReadOnlyFactory() throws IOException {
        List<String> violations = new ArrayList<>();

        try (Stream<Path> files = Files.walk(SOURCE_ROOT)) {
            files.filter(p -> p.toString().endsWith(".java"))
                 .filter(p -> !p.toString().contains("ReadOnlyAwsClientFactory"))
                 .filter(p -> !p.toString().contains("ReadOnlyInterceptor"))
                 .forEach(path -> {
                     try {
                         String source = stripComments(Files.readString(path));
                         // Whatever is left after removing factory-wrapped builders is a bypass.
                         String unwrapped = WRAPPED_BUILDER.matcher(source).replaceAll("");
                         Matcher direct = DIRECT_CLIENT.matcher(unwrapped);
                         while (direct.find()) {
                             violations.add(path.getFileName() + " → " + direct.group().replaceAll("\\s+", ""));
                         }
                     } catch (IOException e) {
                         throw new RuntimeException(e);
                     }
                 });
        }

        assertTrue(violations.isEmpty(),
                "AWS clients MUST be created through ReadOnlyAwsClientFactory.\n" +
                "The following files create AWS clients directly (bypassing read-only guardrails):\n\n" +
                String.join("\n", violations) +
                "\n\nFix: ReadOnlyAwsClientFactory.build(XxxClient.builder(), creds, region)");
    }
}
