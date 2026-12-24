package com.swordshield.file.controller;

import com.swordshield.api.file.AssetFileDto;
import com.swordshield.file.service.FileService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.util.UUID;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;

@RestController
@Tag(name = "文件", description = "文件上传与访问接口")
public class FileController {
    private static final Logger log = LoggerFactory.getLogger(FileController.class);
    private final FileService service;
    public FileController(FileService service) { this.service = service; }

    @PostMapping(value = "/api/file/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "上传用户文件")
    public AssetFileDto upload(@RequestHeader("X-User-Id") Long userId,
                               @RequestPart("file") MultipartFile file) throws Exception {
        return save(file, userId);
    }

    @PostMapping(value = "/api/admin/file/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @Operation(summary = "上传后台公共资源")
    public AssetFileDto uploadPublicAsset(@RequestHeader("X-Admin-Id") Long adminId,
                                          @RequestPart("file") MultipartFile file) throws Exception {
        // 后台上传的是大会公共资源，归属用户留空，上传人在日志中记录。
        var asset = save(file, null);
        log.info("后台公共资源上传 adminId={} objectName={}", adminId, asset.getObjectName());
        return asset;
    }

    private AssetFileDto save(MultipartFile file, Long ownerUserId) throws Exception {
        // Generate unique object name: UUID + original extension
        String originalFilename = file.getOriginalFilename();
        String extension = "";
        if (originalFilename != null && originalFilename.contains(".")) {
            extension = originalFilename.substring(originalFilename.lastIndexOf("."));
        }
        String objectName = UUID.randomUUID().toString() + extension;
        
        AssetFileDto meta = service.putObject(objectName, originalFilename, file.getContentType(), file.getSize(), file.getInputStream(), ownerUserId);
        return meta;
    }

    @GetMapping("/api/file/presigned")
    @Operation(summary = "获取预签名下载链接", description = "生成短期可访问链接")
    public String presigned(@RequestParam String objectName, @RequestParam(defaultValue = "300") int expireSeconds) throws Exception {
        return service.presignedGet(objectName, expireSeconds);
    }

    /** 本地存储模式下的文件直读；生产切 MinIO 时由预签名地址替代。 */
    @GetMapping("/api/file/raw")
    @Operation(summary = "本地文件直读", description = "仅本地存储模式使用")
    public org.springframework.http.ResponseEntity<org.springframework.core.io.Resource> raw(
            @RequestParam String objectName) throws Exception {
        var path = service.localPath(objectName);
        var resource = new org.springframework.core.io.FileSystemResource(path);
        if (!resource.exists() || !resource.isReadable()) {
            return org.springframework.http.ResponseEntity.notFound().build();
        }
        String contentType = java.net.URLConnection.guessContentTypeFromName(objectName);
        if (contentType == null) contentType = "application/octet-stream";
        return org.springframework.http.ResponseEntity.ok()
                .header("Content-Type", contentType)
                .header("Content-Disposition", "inline; filename=\"" + objectName + "\"")
                .body(resource);
    }
}

