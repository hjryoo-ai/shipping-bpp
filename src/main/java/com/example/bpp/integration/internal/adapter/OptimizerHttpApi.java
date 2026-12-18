package com.example.bpp.integration.internal.adapter;

import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.service.annotation.PostExchange;

/**
 * The optimization service as this project defines it ({@code docs/05-integration-batch.md} section 6):
 * {@code POST {base-url}/deployment/solve}. Bodies are JSON text, written and read by the adapter.
 */
interface OptimizerHttpApi {

    @PostExchange(url = "/deployment/solve", contentType = "application/json", accept = "application/json")
    String solve(@RequestBody String problem);
}
