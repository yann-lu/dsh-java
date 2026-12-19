package cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman;

import cn.xiaofuge.deepseek.harness.infrastructure.dao.po.DigitalHumanEndpointPO;

import java.util.Optional;

/**
 * 数字人端点 DAO 契约（内存实现；放在 digitalhuman 包避免被 MyBatis @MapperScan 误扫）。
 */
public interface IDigitalHumanEndpointDao {

    void save(DigitalHumanEndpointPO endpoint);

    Optional<DigitalHumanEndpointPO> findByHumanId(String digitalHumanId);

    void deleteByHumanId(String digitalHumanId);
}
