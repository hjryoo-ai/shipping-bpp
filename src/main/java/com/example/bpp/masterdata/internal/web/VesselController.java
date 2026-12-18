package com.example.bpp.masterdata.internal.web;

import com.example.bpp.masterdata.Vessels;
import jakarta.validation.Valid;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/vessels")
class VesselController {

    private final Vessels vessels;

    VesselController(Vessels vessels) {
        this.vessels = vessels;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public List<VesselResponse> listVessels() {
        return vessels.list().stream().map(VesselResponse::of).toList();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('SCOPE_bpp.masterdata.write')")
    public VesselResponse createVessel(@Valid @RequestBody VesselRequest request) {
        return VesselResponse.of(vessels.create(request.toNewVessel()));
    }

    @PutMapping("/{vesselId}/active")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasAuthority('SCOPE_bpp.masterdata.write')")
    public void setVesselActive(@PathVariable long vesselId, @Valid @RequestBody ActiveRequest request) {
        vessels.setActive(vesselId, request.active());
    }
}
