package com.example.bpp.platform.internal.web;

import com.example.bpp.platform.JobService;
import com.example.bpp.platform.JobView;
import com.example.bpp.shared.NotFoundException;
import java.util.UUID;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/jobs")
class JobController {

    private final JobService jobs;

    JobController(JobService jobs) {
        this.jobs = jobs;
    }

    @GetMapping("/{jobId}")
    @PreAuthorize("hasAuthority('SCOPE_bpp.read')")
    public JobView getJob(@PathVariable UUID jobId) {
        return jobs.find(jobId).orElseThrow(() -> new NotFoundException("Job", jobId));
    }
}
