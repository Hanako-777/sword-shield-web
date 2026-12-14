package com.swordshield.content.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;
import com.swordshield.common.AuthUtils;
import com.swordshield.common.PageResult;
import com.swordshield.content.dto.AchievementDto;
import com.swordshield.content.dto.ArticleSubmitRequest;
import com.swordshield.content.dto.ContentArticleDto;
import com.swordshield.content.dto.CreateMaterialRequest;
import com.swordshield.content.dto.CreateMediaRequest;
import com.swordshield.content.dto.ExhibitorDto;
import com.swordshield.content.dto.MaterialDto;
import com.swordshield.content.dto.MediaAssetDto;
import com.swordshield.content.service.ContentService;
import org.springframework.web.bind.annotation.*;
import java.util.Map;
import jakarta.validation.Valid;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@RequestMapping("/api/content")
@Tag(name = "内容", description = "文章、展商、成就、素材与媒体接口")
public class ContentController {
    private final ContentService service;

    public ContentController(ContentService service) { this.service = service; }

    @GetMapping("/articles")
    @Operation(summary = "文章列表", description = "按分页、分类筛选文章，支持通过 excludeCategory 排除指定分类")
    public PageResult<ContentArticleDto> articles(@RequestParam(name = "page", defaultValue = "0") int page,
                                                  @RequestParam(name = "size", defaultValue = "10") int size,
                                                  @RequestParam(name = "category", required = false) String category,
                                                  @RequestParam(name = "excludeCategory", required = false) String excludeCategory) {
        return service.listArticles(page, size, category, excludeCategory);
    }

    @GetMapping("/article")
    @Operation(summary = "文章详情", description = "根据 ID 获取文章内容")
    public ContentArticleDto article(@RequestParam("id") Long id) { return service.articleDetail(id); }

    @GetMapping("/exhibitors")
    @Operation(summary = "展商列表", description = "分页查询参展企业/机构")
    public PageResult<ExhibitorDto> exhibitors(@RequestParam(name = "page", defaultValue = "0") int page,
                                                    @RequestParam(name = "size", defaultValue = "10") int size) {
        return service.listExhibitors(page, size);
    }

    @GetMapping("/exhibitor")
    @Operation(summary = "展商详情", description = "根据 ID 获取展商信息")
    public ExhibitorDto exhibitor(@RequestParam("id") Long id) { return service.exhibitorDetail(id); }

    @GetMapping("/achievements")
    @Operation(summary = "成就列表", description = "分页查询成果/案例")
    public PageResult<AchievementDto> achievements(@RequestParam(name = "page", defaultValue = "0") int page,
                                                      @RequestParam(name = "size", defaultValue = "10") int size) {
        return service.listAchievements(page, size);
    }

    @GetMapping("/achievement")
    @Operation(summary = "成就详情", description = "根据 ID 获取成就内容")
    public AchievementDto achievement(@RequestParam("id") Long id) { return service.achievementDetail(id); }

    @PostMapping("/article/submit")
    @Operation(summary = "提交文章", description = "UGC 投稿入口，提交标题、摘要、正文等信息")
    public ContentArticleDto submit(@Valid @RequestBody ArticleSubmitRequest body) {
        ContentArticleDto saved = service.submitArticle(
                body.getTitle(),
                body.getSummary(),
                body.getBody(),
                body.getCoverUrl(),
                (body.getCategory() == null || body.getCategory().isBlank()) ? "UGC" : body.getCategory().trim()
        );
        return saved;
    }

    @GetMapping("/materials")
    @Operation(summary = "资料列表", description = "分页查询会议资料、幻灯、白皮书等")
    public PageResult<MaterialDto> materials(@RequestParam(name = "page", defaultValue = "0") int page,
                                                   @RequestParam(name = "size", defaultValue = "10") int size) {
        return service.listMaterials(page, size);
    }

    @GetMapping("/material")
    @Operation(summary = "资料详情", description = "根据 ID 获取资料元信息")
    public MaterialDto material(@RequestParam("id") Long id) { return service.materialDetail(id); }

    @PostMapping("/material")
    @Operation(summary = "新建资料", description = "创建资料元数据，支持上传后的对象信息对接")
    public MaterialDto createMaterial(
            @RequestHeader(name = "Authorization", required = false) String authorization,
            @RequestHeader(name = "X-Auth-Subject", required = false) String subjectHeader,
            @Valid @RequestBody CreateMaterialRequest body) {
        AuthUtils.requireAdminSubject(subjectHeader, authorization);
        long size = body.getSize() == null ? 0L : body.getSize();
        return service.createMaterial(body.getTitle(), body.getSpeaker(), body.getObjectName(), body.getContentType(), size);
    }

    @DeleteMapping("/material/{id}")
    @Operation(summary = "删除资料", description = "根据 ID 删除资料元信息")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMaterial(
            @RequestHeader(name = "Authorization", required = false) String authorization,
            @RequestHeader(name = "X-Auth-Subject", required = false) String subjectHeader,
            @PathVariable("id") Long id) {
        AuthUtils.requireAdminSubject(subjectHeader, authorization);
        service.deleteMaterial(id);
    }

    @GetMapping("/media")
    @Operation(summary = "媒体素材列表", description = "分页查询视频/音频/图片等媒体资产，可按类型过滤")
    public PageResult<MediaAssetDto> mediaList(@RequestParam(name = "page", defaultValue = "0") int page,
                                                   @RequestParam(name = "size", defaultValue = "10") int size,
                                                   @RequestParam(name = "type", required = false) String type) {
        return service.listMedia(page, size, type);
    }

    @GetMapping("/media/item")
    @Operation(summary = "媒体详情", description = "根据 ID 获取单个媒体资产信息")
    public MediaAssetDto media(@RequestParam("id") Long id) { return service.mediaDetail(id); }

    @PostMapping("/media")
    @Operation(summary = "创建媒体素材", description = "上传后的媒体元数据登记，可关联文章 ID")
    public MediaAssetDto createMedia(
            @RequestHeader(name = "Authorization", required = false) String authorization,
            @RequestHeader(name = "X-Auth-Subject", required = false) String subjectHeader,
            @Valid @RequestBody CreateMediaRequest body) {
        AuthUtils.requireAdminSubject(subjectHeader, authorization);
        if (body.getArticleId() != null) {
            return service.createMedia(body.getTitle(), body.getSummary(), body.getType(),
                    body.getObjectName(), body.getCoverUrl(), body.getArticleId());
        }
        return service.createMedia(body.getTitle(), body.getSummary(), body.getType(),
                body.getObjectName(), body.getCoverUrl());
    }
    
    @GetMapping("/media/by-article")
    @Operation(summary = "按文章查询媒体", description = "通过文章 ID 获取关联媒体列表")
    public java.util.List<MediaAssetDto> getMediaByArticle(@RequestParam("articleId") Long articleId) {
        return service.getMediaByArticleId(articleId);
    }

    @DeleteMapping("/media/{id}")
    @Operation(summary = "删除媒体素材", description = "根据 ID 删除媒体资产")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteMedia(
            @RequestHeader(name = "Authorization", required = false) String authorization,
            @RequestHeader(name = "X-Auth-Subject", required = false) String subjectHeader,
            @PathVariable("id") Long id) {
        AuthUtils.requireAdminSubject(subjectHeader, authorization);
        service.deleteMedia(id);
    }
}
