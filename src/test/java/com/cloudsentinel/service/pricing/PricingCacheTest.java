package com.cloudsentinel.service.pricing;

import com.cloudsentinel.config.CacheConfig;
import com.github.benmanes.caffeine.cache.Cache;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.cache.CacheManager;
import org.springframework.cache.annotation.EnableCaching;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/** Runs the real PricingService behind Spring's cache proxy. The API is paused, so nothing touches the network. */
class PricingCacheTest {

    @Configuration
    @EnableCaching
    @Import({CacheConfig.class, RegionalPricingData.class, FallbackPricing.class, PricingService.class})
    static class Config {}

    private AnnotationConfigApplicationContext context;
    private PricingService pricing;
    private FallbackPricing fallback;

    @BeforeEach
    void start() {
        context = new AnnotationConfigApplicationContext(Config.class);
        pricing = context.getBean(PricingService.class);
        fallback = context.getBean(FallbackPricing.class);
        pricing.apiFailed("test", new RuntimeException("simulated outage"));
        pricing.skipCache();
    }

    @AfterEach
    void stop() {
        context.close();
    }

    @Test
    void methodsWithTheSameArgumentsDoNotShareACacheEntry() {
        double nat = pricing.getNatGatewayPrice("us-east-1");
        double s3 = pricing.getS3PricePerGb("us-east-1");

        assertEquals(fallback.getNatGatewayPrice("us-east-1"), nat);
        assertEquals(fallback.getS3PricePerGb("us-east-1"), s3);
        assertNotEquals(nat, s3);
    }

    @Test
    void fallbackAfterAnApiFailureIsNotCached() {
        pricing.getEc2Price("t3.micro", "us-east-1");
        pricing.getNatGatewayPrice("us-east-1");

        assertEquals(0, cacheSize());
    }

    @SuppressWarnings("unchecked")
    private long cacheSize() {
        var cache = (Cache<Object, Object>) context.getBean(CacheManager.class).getCache("pricing").getNativeCache();
        return cache.estimatedSize();
    }
}
