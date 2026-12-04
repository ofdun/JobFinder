package com.ofdun.jobfinder.features.resume.data.postgres.repository;

import com.ofdun.jobfinder.features.clients.vector.VectorClient;
import com.ofdun.jobfinder.features.matching.domain.model.MatchResultModel;
import com.ofdun.jobfinder.features.resume.domain.model.ResumeModel;
import com.ofdun.jobfinder.features.resume.domain.repository.VectorResumeRepository;
import io.micrometer.observation.annotation.Observed;
import io.qdrant.client.PointIdFactory;
import io.qdrant.client.VectorsFactory;
import io.qdrant.client.grpc.Points;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.distributed", havingValue = "false", matchIfMissing = true)
public class QdrantResumeRepository implements VectorResumeRepository {
    private final VectorClient client;

    @Override
    @Observed(
            name = "jobfinder.resume.repository.createResume",
            contextualName = "Qdrant: создание резюме",
            lowCardinalityKeyValues = {
                "feature",
                "resume",
                "layer",
                "repository",
                "storage",
                "Qdrant"
            })
    public Long createResume(ResumeModel resumeModel) {
        return saveResume(resumeModel).getId();
    }

    @Override
    @Observed(
            name = "jobfinder.resume.repository.getResumeById",
            contextualName = "Qdrant: получение резюме по ID",
            lowCardinalityKeyValues = {
                "feature",
                "resume",
                "layer",
                "repository",
                "storage",
                "Qdrant"
            })
    public Optional<ResumeModel> getResumeById(Long resumeId) {
        try {
            var resp =
                    client.getClient()
                            .retrieveAsync(
                                    client.getCollectionName(),
                                    PointIdFactory.id(resumeId),
                                    true,
                                    true,
                                    null)
                            .get();

            if (resp == null || resp.isEmpty()) {
                return Optional.empty();
            }

            var embedding = resp.getFirst().getVectors().getVector().getDense().getDataList();

            var model = new ResumeModel(resumeId);
            model.setEmbedding(embedding);
            return Optional.of(model);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    @Observed(
            name = "jobfinder.resume.repository.updateResume",
            contextualName = "Qdrant: обновление резюме",
            lowCardinalityKeyValues = {
                "feature",
                "resume",
                "layer",
                "repository",
                "storage",
                "Qdrant"
            })
    public ResumeModel updateResume(ResumeModel resumeModel) {
        return saveResume(resumeModel);
    }

    @Override
    @Observed(
            name = "jobfinder.resume.repository.getMostSimilarResumes",
            contextualName = "Qdrant: поиск похожих резюме",
            lowCardinalityKeyValues = {
                "feature",
                "resume",
                "layer",
                "repository",
                "storage",
                "Qdrant"
            })
    public List<MatchResultModel> getMostSimilarResumes(List<Float> embedding, Integer maxAmount) {
        try {
            var points =
                    client.getClient()
                            .searchAsync(
                                    Points.SearchPoints.newBuilder()
                                            .setCollectionName(client.getCollectionName())
                                            .addAllVector(embedding)
                                            .setLimit(maxAmount)
                                            .build())
                            .get();
            return points.stream()
                    .map(p -> new MatchResultModel(p.getId().getNum(), p.getScore()))
                    .toList();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Override
    @Observed(
            name = "jobfinder.resume.repository.deleteResume",
            contextualName = "Qdrant: удаление резюме",
            lowCardinalityKeyValues = {
                "feature",
                "resume",
                "layer",
                "repository",
                "storage",
                "Qdrant"
            })
    public Boolean deleteResume(Long resumeId) {
        var id = PointIdFactory.id(resumeId);

        var res = true;
        try {
            client.getClient().deleteAsync(client.getCollectionName(), List.of(id)).get();
        } catch (Exception e) {
            res = false;
        }

        return res;
    }

    private ResumeModel saveResume(ResumeModel resumeModel) {
        var id = PointIdFactory.id(resumeModel.getId());
        var vectors = VectorsFactory.vectors(resumeModel.getEmbedding());

        try {
            client.getClient()
                    .upsertAsync(
                            client.getCollectionName(),
                            List.of(
                                    Points.PointStruct.newBuilder()
                                            .setId(id)
                                            .setVectors(vectors)
                                            .build()))
                    .get();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }

        return resumeModel;
    }
}
