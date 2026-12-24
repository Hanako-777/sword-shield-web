package com.swordshield.activity.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ResponseStatus;
import com.swordshield.activity.service.ActivityAdminService;
import com.swordshield.api.activity.ActivityDto;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import org.springframework.data.domain.Page;
import org.springframework.web.bind.annotation.*;

import java.util.Map;

@RestController
@RequestMapping("/api/activity/admin/activities")
@Tag(name = "活动管理（管理员/活动服务）", description = "活动服务内部的管理员活动 CRUD 接口")
public class AdminActivityController {
    private final ActivityAdminService activityService;

    public AdminActivityController(ActivityAdminService activityService) {
        this.activityService = activityService;
    }

    @GetMapping
    @Operation(summary = "全部活动列表", description = "管理员查询全部活动")
    public java.util.List<ActivityDto> getAll(
            @RequestHeader("X-Admin-Id") Long adminId) {
        return activityService.getAll();
    }

    @GetMapping("/list")
    @Operation(summary = "分页查询活动", description = "管理员分页查询活动列表")
    public Map<String, Object> list(
            @RequestHeader("X-Admin-Id") Long adminId,
            @RequestParam(name = "page", defaultValue = "0") int page,
            @RequestParam(name = "size", defaultValue = "10") int size) {
        Page<ActivityDto> p = activityService.list(page, size);
        return Map.of(
                "items", p.getContent(),
                "total", p.getTotalElements(),
                "page", p.getNumber(),
                "size", p.getSize()
        );
    }

    @GetMapping("/{id}")
    @Operation(summary = "活动详情（管理员）", description = "根据 ID 查询活动详情")
    public ActivityDto get(
            @RequestHeader("X-Admin-Id") Long adminId,
            @PathVariable("id") Long id) {
        return activityService.getById(id);
    }

    @PostMapping
    @Operation(summary = "创建活动", description = "管理员创建新活动")
    public ActivityDto create(
            @RequestHeader("X-Admin-Id") Long adminId,
            @RequestBody ActivityDto activity) {
        return activityService.create(activity);
    }

    @PutMapping("/{id}")
    @Operation(summary = "更新活动", description = "管理员修改活动信息")
    public ActivityDto update(
            @RequestHeader("X-Admin-Id") Long adminId,
            @PathVariable("id") Long id,
            @RequestBody ActivityDto activity) {
        return activityService.update(id, activity);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "删除活动", description = "管理员删除活动")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(
            @RequestHeader("X-Admin-Id") Long adminId,
            @PathVariable("id") Long id) {
        activityService.delete(id);
    }
}
