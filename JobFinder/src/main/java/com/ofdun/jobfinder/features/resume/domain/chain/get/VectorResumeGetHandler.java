package com.ofdun.jobfinder.features.resume.domain.chain.get;

import com.ofdun.jobfinder.features.resume.domain.chain.ResumeHandler;
import com.ofdun.jobfinder.features.resume.domain.model.ResumeModel;
import com.ofdun.jobfinder.features.resume.domain.repository.VectorResumeRepository;
import com.ofdun.jobfinder.features.resume.exception.ResumeNotFoundException;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.distributed", havingValue = "false", matchIfMissing = true)
public class VectorResumeGetHandler extends ResumeHandler {
    private final VectorResumeRepository resumeRepository;

    @Override
    protected Optional<ResumeModel> execute(ResumeModel resume) {
        var resumeEmbeddings =
                resumeRepository
                        .getResumeById(resume.getId())
                        .orElseThrow(() -> new ResumeNotFoundException(resume.getId()));
        resume.setEmbedding(resumeEmbeddings.getEmbedding());
        return Optional.of(resume);
    }
}
