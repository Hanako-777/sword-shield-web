package com.swordshield.user.service;

import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
import com.swordshield.user.domain.AdminUser;
import com.swordshield.user.repository.AdminUserRepository;
import com.swordshield.user.service.LoginSecurityService.AccountType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;

/** 管理员账号认证与实时账号状态检查。 */
@Service
public class AdminAuthService {
    private final AdminUserRepository adminUserRepo;
    private final LoginSecurityService loginSecurityService;
    private final BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();

    public AdminAuthService(AdminUserRepository adminUserRepo, LoginSecurityService loginSecurityService) {
        this.adminUserRepo = adminUserRepo;
        this.loginSecurityService = loginSecurityService;
    }

    /** 核对登录凭证和账号状态，成功返回本次读取的管理员。 */
    public AdminUser authenticate(String username, String password, String clientIp) {
        // 1. 执行管理端 IP 限流和账号锁定检查。
        loginSecurityService.beforeLogin(AccountType.ADMIN, username, clientIp);

        // 2. 核对账号密码；只对凭证错误累计失败次数。
        AdminUser admin = adminUserRepo.findByUsername(username).orElse(null);
        if (admin == null || !encoder.matches(password, admin.getPasswordHash())) {
            loginSecurityService.recordFailure(AccountType.ADMIN, username);
            throw new BusinessException(ErrorCode.UNAUTHORIZED, "用户名或密码错误");
        }

        // 3. 凭证正确后检查账号状态，正常登录清除失败记录。
        requireEnabled(admin);
        loginSecurityService.clearFailures(AccountType.ADMIN, username);
        return admin;
    }

    /** 按会话中的稳定管理员 ID 查询账号，确保每次鉴权使用当前状态。 */
    public AdminUser currentAdmin(Long adminId) {
        AdminUser admin = adminUserRepo.findById(adminId)
                .orElseThrow(() -> new BusinessException(ErrorCode.ADMIN_SESSION_INVALID));
        requireEnabled(admin);
        return admin;
    }

    private static void requireEnabled(AdminUser admin) {
        if (admin.getStatus() == null || admin.getStatus() != 1) {
            throw new BusinessException(ErrorCode.ACCOUNT_DISABLED);
        }
    }
}
