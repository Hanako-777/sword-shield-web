package com.swordshield.activity;

import com.swordshield.activity.domain.Activity;
import com.swordshield.activity.repository.ActivityRegistrationRepository;
import com.swordshield.activity.repository.ActivityRepository;
import com.swordshield.activity.repository.LikeRecordRepository;
import com.swordshield.activity.service.ActivityService;
import com.swordshield.common.BusinessException;
import com.swordshield.common.ErrorCode;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.cache.CacheManager;

import java.time.Instant;
import java.util.Optional;

public class ActivityServiceTest {
    @Test
    void testRegisterTimeWindowAndCapacity() {
        ActivityRepository ar = Mockito.mock(ActivityRepository.class);
        ActivityRegistrationRepository rr = Mockito.mock(ActivityRegistrationRepository.class);
        LikeRecordRepository likeRecordRepository = Mockito.mock(LikeRecordRepository.class);
        CacheManager cacheManager = Mockito.mock(CacheManager.class);
        ActivityService service = new ActivityService(ar, rr, likeRecordRepository, cacheManager);

        Instant now = Instant.now();
        Activity act = new Activity();
        act.setId(10L);
        act.setStartTime(now.plusSeconds(3600));
        act.setEndTime(now.plusSeconds(7200));
        act.setMaxRegistrations(1);
        Mockito.when(ar.findById(10L)).thenReturn(Optional.of(act));
        Mockito.when(ar.incrementCurrentRegistrationsIfAvailable(10L)).thenReturn(1, 0);

        service.register(1L, 10L, "web");

        BusinessException full = Assertions.assertThrows(BusinessException.class, () -> service.register(2L, 10L, "web"));
        Assertions.assertEquals(ErrorCode.BAD_REQUEST, full.error);
        Assertions.assertEquals("活动报名人数已满", full.getMessage());

        // 活动不存在应返回 NOT_FOUND。
        BusinessException missing = Assertions.assertThrows(BusinessException.class, () -> service.register(2L, 99L, "web"));
        Assertions.assertEquals(ErrorCode.NOT_FOUND, missing.error);
        Assertions.assertEquals("活动不存在", missing.getMessage());
    }
}

