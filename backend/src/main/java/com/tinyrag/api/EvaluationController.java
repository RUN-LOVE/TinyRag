package com.tinyrag.api;

import com.tinyrag.auth.AuthFilter;
import com.tinyrag.evaluation.Evaluation.Report;
import com.tinyrag.evaluation.Evaluation.Submission;
import com.tinyrag.evaluation.EvaluationService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/admin/evaluations")
public class EvaluationController {
    private final EvaluationService service;

    public EvaluationController(EvaluationService service) {
        this.service = service;
    }

    @PostMapping
    @ResponseStatus(HttpStatus.ACCEPTED)
    public Map<String, String> submit(HttpServletRequest request, @Valid @RequestBody Submission input) {
        return Map.of("id", service.submit(admin(request), input));
    }

    @GetMapping
    public List<Report> list(HttpServletRequest request, @RequestParam(defaultValue="1") int page) {
        admin(request);
        return service.list(page);
    }

    @GetMapping("/{id}")
    public Report detail(HttpServletRequest request, @PathVariable String id) {
        admin(request);
        return service.detail(id);
    }

    private String admin(HttpServletRequest request) {
        var actor = AuthFilter.current(request);
        if (!"admin".equals(actor.role)) throw new ResponseStatusException(HttpStatus.FORBIDDEN, "仅平台管理员可访问测评");
        return actor.id;
    }
}
