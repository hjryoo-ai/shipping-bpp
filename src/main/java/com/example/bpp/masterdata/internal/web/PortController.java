package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.Ports;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/ports")
class PortController {

    private final Ports ports;

    PortController(Ports ports) {
        this.ports = ports;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<PortResponse> listPorts() {
        return ports.list().stream().map(PortResponse::of).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCOPE_bpp.masterdata.write')")
    public PortResponse createPort(@Valid @RequestBody PortRequest request) {
        return PortResponse.of(ports.create(request.toNewPort()));
    }
}
