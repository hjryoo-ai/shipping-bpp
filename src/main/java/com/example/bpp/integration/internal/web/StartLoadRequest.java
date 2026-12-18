package com.example.bpp.integration.internal.web;

import com.example.bpp.integration.internal.domain.Feed;
import com.example.bpp.integration.internal.domain.SourceSystem;
import jakarta.validation.constraints.NotNull;

/** The request body of {@code startLoad}. */
record StartLoadRequest(@NotNull SourceSystem source, @NotNull Feed feed) {}
