package com.example.bpp.integration.internal.adapter;

import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.service.annotation.GetExchange;

/**
 * The HTTP feed of a source as this project defines it ({@code docs/05-integration-batch.md} section 3):
 * {@code GET {base-url}/feeds/{feed}?cursor={cursor}}. The body is read as text and parsed by the client.
 */
interface FeedHttpApi {

    @GetExchange(url = "/feeds/{feed}", accept = "application/json")
    String fetch(@PathVariable("feed") String feed, @RequestParam(name = "cursor", required = false) String cursor);
}
