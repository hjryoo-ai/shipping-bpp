/**
 * Source system adapters, staging, reconciliation, load jobs and the optimizer HTTP adapter.
 */
@ApplicationModule(allowedDependencies = {"shared", "platform", "masterdata", "voyage", "deployment", "performance"})
package com.example.bpp.integration;

import org.springframework.modulith.ApplicationModule;
