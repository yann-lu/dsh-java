package cn.xiaofuge.deepseek.harness.domain.schedule;

import cn.xiaofuge.deepseek.harness.domain.schedule.model.entity.ScheduleRecord;
import cn.xiaofuge.deepseek.harness.domain.schedule.model.valobj.ScheduleView;

import java.time.Duration;
import java.time.Instant;
import java.util.List;

/**
 * 调度服务接口。
 *
 * @author luyan
 */
public interface IScheduleService {

    ScheduleRecord createAfter(String sessionId, String prompt, Duration delay);

    ScheduleRecord createAt(String sessionId, String prompt, Instant target);

    ScheduleRecord createEvery(String sessionId, String prompt, Duration interval);

    List<ScheduleView> list(String sessionId);

    boolean delete(String sessionId, String id);

    List<ScheduleRecord> drive(String sessionId, Instant now);
}
