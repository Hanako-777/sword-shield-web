package com.swordshield.content.service;

import com.swordshield.api.file.rpc.FileInternalRpcService;
import com.swordshield.common.dubbo.RpcResults;
import org.apache.dubbo.config.annotation.DubboReference;
import org.springframework.stereotype.Service;

/** 内容服务通过内部 RPC 保存已经渲染出的海报。 */
@Service
public class FileServiceClient {
    @DubboReference(check = false)
    private FileInternalRpcService fileInternalRpcService;

    /** 上传 PNG 海报，按已落库的用户 ID 记录归属并返回访问地址。 */
    public String uploadAndPresign(byte[] bytes, String filename, Long ownerUserId, int expireSeconds) {
        return RpcResults.unwrap(fileInternalRpcService.uploadAndPresign(
                bytes, filename, "image/png", ownerUserId, expireSeconds));
    }
}
