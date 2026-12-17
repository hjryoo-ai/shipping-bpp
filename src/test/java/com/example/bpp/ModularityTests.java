package com.example.bpp;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModule;
import org.springframework.modulith.core.ApplicationModules;

class ModularityTests {

    private static final ApplicationModules MODULES = ApplicationModules.of(BppApplication.class);

    @Test
    void detectsTheEightModules() {
        assertThat(MODULES.stream().map(ApplicationModule::getIdentifier).map(Object::toString))
                .containsExactlyInAnyOrder(
                        "shared",
                        "platform",
                        "masterdata",
                        "planning",
                        "voyage",
                        "deployment",
                        "performance",
                        "integration");
    }

    @Test
    void verifiesModuleDependencies() {
        MODULES.verify();
    }
}
