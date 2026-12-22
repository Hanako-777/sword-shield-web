package com.swordshield.content.service;

import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
import com.swordshield.content.domain.PosterJob;
import com.swordshield.content.domain.PosterJobStatus;
import com.swordshield.content.dto.PosterJobCreateResponse;
import com.swordshield.content.dto.PosterJobStatusResponse;
import com.swordshield.content.repository.PosterJobRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;

import java.time.Instant;
import java.util.UUID;

/**
 * 海报任务服务。
 *
 * <p>负责创建海报生成任务（落库为 {@link com.swordshield.content.domain.PosterJob}），
 * 并触发投递（由 {@link com.swordshield.content.service.PosterJobDispatchRetryService} 负责重试与调度）。
 */
@Service
public class PosterJobService {
    private static final Logger log = LoggerFactory.getLogger(PosterJobService.class);

    private final PosterJobRepository posterJobRepository;
    private final PosterJobDispatchRetryService dispatchRetryService;

    public PosterJobService(PosterJobRepository posterJobRepository,
                            PosterJobDispatchRetryService dispatchRetryService) {
        this.posterJobRepository = posterJobRepository;
        this.dispatchRetryService = dispatchRetryService;
    }

    public PosterJobCreateResponse createJob(String subject, String title, String subtitle) {
        if (!StringUtils.hasText(subject)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        if (!StringUtils.hasText(title)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "title 不能为空");
        }
        if (!StringUtils.hasText(subtitle)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "subtitle 不能为空");
        }

        Instant now = Instant.now();
        String jobId = UUID.randomUUID().toString().replace("-", "");

        PosterJob job = new PosterJob();
        job.setId(jobId);
        job.setSubject(subject.trim());
        job.setTitle(title.trim());
        job.setSubtitle(subtitle.trim());
        job.setStatus(PosterJobStatus.PENDING);
        job.setCreatedAt(now);
        job.setUpdatedAt(now);
        posterJobRepository.save(job);
        try {
            dispatchRetryService.dispatchNow(jobId);
        } catch (Exception e) {
            log.warn("Poster job dispatch service failed: {}", jobId, e);
        }
        return new PosterJobCreateResponse(jobId);
    }

    public PosterJobStatusResponse getJobStatus(String subject, String jobId) {
        if (!StringUtils.hasText(subject)) {
            throw new BusinessException(ErrorCode.UNAUTHORIZED);
        }
        if (!StringUtils.hasText(jobId)) {
            throw new BusinessException(ErrorCode.BAD_REQUEST, "jobId 不能为空");
        }

        PosterJob job = posterJobRepository.findById(jobId).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (!subject.trim().equals(job.getSubject())) {
            throw new BusinessException(ErrorCode.PERMISSION_DENIED, "无权限访问该任务");
        }

        PosterJobStatusResponse res = new PosterJobStatusResponse();
        res.setJobId(job.getId());
        res.setStatus(job.getStatus());
        res.setUrl(job.getResultUrl());
        res.setErrorMessage(job.getErrorMessage());
        res.setDispatchAttempts(job.getDispatchAttempts());
        res.setDispatchLastError(job.getDispatchLastError());
        res.setDispatchLastAttemptAt(job.getDispatchLastAttemptAt());
        res.setDispatchNextRetryAt(job.getDispatchNextRetryAt());
        return res;
    }
}
