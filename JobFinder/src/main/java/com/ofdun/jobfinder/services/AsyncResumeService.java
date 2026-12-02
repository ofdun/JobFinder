package com.ofdun.jobfinder.services;

import com.ofdun.jobfinder.common.domain.model.*;
import com.ofdun.jobfinder.contracts.ResumeChanged;
import com.ofdun.jobfinder.features.resume.domain.chain.update.RelationalResumeUpdateHandler;
import com.ofdun.jobfinder.features.resume.domain.model.*;
import com.ofdun.jobfinder.features.resume.domain.repository.RelationalResumeRepository;
import com.ofdun.jobfinder.features.resume.domain.service.ResumeService;
import com.ofdun.jobfinder.features.resume.exception.ResumeNotFoundException;
import com.ofdun.jobfinder.services.runtime.Telemetry;
import java.util.*;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
@ConditionalOnProperty(name = "app.distributed", havingValue = "true")
public class AsyncResumeService implements ResumeService {
    private final RelationalResumeRepository repository;
    private final RelationalResumeUpdateHandler updates;
    private final JdbcTemplate jdbc;

    public AsyncResumeService(
            RelationalResumeRepository repository,
            RelationalResumeUpdateHandler updates,
            JdbcTemplate jdbc) {
        this.repository = repository;
        this.updates = updates;
        this.jdbc = jdbc;
    }

    private void lock(long id) {
        jdbc.query("SELECT pg_advisory_xact_lock(?)", rs -> {}, -id);
    }

    private void enqueue(long id, boolean deleted) {
        long version =
                jdbc.queryForObject("SELECT nextval('jobfinder.resume_event_version')", Long.class);
        String eventId = UUID.randomUUID().toString();
        String text =
                deleted
                        ? ""
                        : repository
                                .getResumeById(id)
                                .orElseThrow(() -> new ResumeNotFoundException(id))
                                .toString();
        var event =
                ResumeChanged.newBuilder()
                        .setEventId(eventId)
                        .setResumeId(id)
                        .setVersion(version)
                        .setDeleted(deleted)
                        .setText(text)
                        .setTraceParent(Telemetry.parent())
                        .build();
        jdbc.update(
                "INSERT INTO"
                    + " jobfinder.event_outbox(event_id,aggregate_id,version,payload,trace_parent)"
                    + " VALUES (?,?,?,?,?)",
                eventId,
                id,
                version,
                event.toByteArray(),
                Telemetry.parent());
    }

    public Long createResume(ResumeModel model) {
        var id = repository.createResume(model);
        enqueue(id, false);
        return id;
    }

    @Transactional(readOnly = true)
    public Optional<ResumeModel> getResumeById(Long id) {
        return repository.getResumeById(id);
    }

    public Optional<ResumeModel> replaceResume(ResumeModel model) {
        lock(model.getId());
        var old =
                repository
                        .getResumeById(model.getId())
                        .orElseThrow(() -> new ResumeNotFoundException(model.getId()));
        if (!old.getApplicantId().equals(model.getApplicantId()))
            throw new IllegalArgumentException("Resume owner cannot change");
        model.setDate(old.getDate());
        var result = repository.updateResume(model);
        enqueue(model.getId(), false);
        return Optional.ofNullable(result);
    }

    public Optional<ResumeModel> updateResume(ResumeModel model) {
        lock(model.getId());
        var result = updates.handle(model);
        enqueue(model.getId(), false);
        return result;
    }

    public Boolean deleteResume(Long id) {
        lock(id);
        boolean result = repository.deleteResume(id);
        if (result) enqueue(id, true);
        return result;
    }

    @Transactional(readOnly = true)
    public PageResult<ResumeModel> searchResumes(
            ResumeSearchFilter filter, OffsetPagination pagination) {
        var p = pagination == null ? OffsetPagination.builder().build() : pagination;
        return repository.searchResumes(
                filter,
                Math.min(100, Math.max(1, p.getLimit())),
                Math.max(0, p.getOffset()),
                p.getSortBy(),
                p.isSortDesc());
    }
}
