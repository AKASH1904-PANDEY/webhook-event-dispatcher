package com.webhookdispatcher.controller;

import com.webhookdispatcher.dto.DlqEventResponse;
import com.webhookdispatcher.entity.DlqStatus;
import com.webhookdispatcher.service.DlqService;
import java.util.UUID;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.data.web.PageableDefault;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST API for inspecting and resolving Dead-Letter Queue (DLQ) events.
 */
@RestController
@RequestMapping("/api/v1/dlq")
public class DlqController {

    private final DlqService dlqService;

    public DlqController(DlqService dlqService) {
        this.dlqService = dlqService;
    }

    @GetMapping
    public ResponseEntity<Page<DlqEventResponse>> list(
            @RequestParam(required = false) DlqStatus status,
            @RequestParam(required = false) String clientId,
            @PageableDefault(size = 20, sort = "failedAt", direction = Sort.Direction.DESC) Pageable pageable
    ) {
        return ResponseEntity.ok(dlqService.list(status, clientId, pageable));
    }

    @GetMapping("/{id}")
    public ResponseEntity<DlqEventResponse> getById(@PathVariable UUID id) {
        return ResponseEntity.ok(dlqService.getById(id));
    }

    @PostMapping("/{id}/replay")
    public ResponseEntity<DlqEventResponse> replay(@PathVariable UUID id) {
        return ResponseEntity.ok(dlqService.replay(id));
    }

    @PostMapping("/{id}/discard")
    public ResponseEntity<DlqEventResponse> discard(@PathVariable UUID id) {
        return ResponseEntity.ok(dlqService.discard(id));
    }
}
