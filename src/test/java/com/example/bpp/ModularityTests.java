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

    /** Business modules never know {@code integration}; it calls them, not the other way round. */
    @Test
    void noModuleDependsOnIntegration() {
        MODULES.stream()
                .filter(module -> !module.getIdentifier().toString().equals("integration"))
                .forEach(module -> assertThat(module.getAllDependencies(MODULES).containsModuleNamed("integration"))
                        .as("%s depends on integration", module.getIdentifier())
                        .isFalse());
    }

    @Test
    void integrationDependsOnlyOnTheAllowedModules() {
        ApplicationModule integration = MODULES.getModuleByName("integration").orElseThrow();

        assertThat(integration.getDirectDependencies(MODULES).uniqueModules().map(m -> m.getIdentifier().toString()))
                .isSubsetOf("shared", "platform", "masterdata", "voyage", "deployment", "performance")
                .contains("platform", "masterdata", "voyage", "deployment", "performance");
    }
}
