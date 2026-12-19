package cn.xiaofuge.deepseek.harness.infrastructure.digitalhuman;

import cn.xiaofuge.deepseek.harness.infrastructure.dao.po.DigitalHumanEndpointPO;
import org.springframework.stereotype.Repository;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 数字人端点内存 DAO 实现（单机练习阶段；重启即丢）。
 */
@Repository
public class InMemoryDigitalHumanEndpointDao implements IDigitalHumanEndpointDao {

    private final Map<String, DigitalHumanEndpointPO> store = new ConcurrentHashMap<>();

    @Override
    public void save(DigitalHumanEndpointPO endpoint) {
        store.put(endpoint.digitalHumanId(), endpoint);
    }

    @Override
    public Optional<DigitalHumanEndpointPO> findByHumanId(String digitalHumanId) {
        return Optional.ofNullable(store.get(digitalHumanId));
    }

    @Override
    public void deleteByHumanId(String digitalHumanId) {
        store.remove(digitalHumanId);
    }
}
