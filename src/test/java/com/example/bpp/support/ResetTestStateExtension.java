package com.example.bpp.support;

import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/** Before each test: empty business tables, reset the clock. Registered by {@link IntegrationTest}. */
public final class ResetTestStateExtension implements BeforeEachCallback {

    @Override
    public void beforeEach(ExtensionContext context) {
        ApplicationContext applicationContext = SpringExtension.getApplicationContext(context);
        applicationContext.getBean(DatabaseCleaner.class).truncateBusinessTables();
        applicationContext.getBean(TestClock.class).reset();
    }
}
