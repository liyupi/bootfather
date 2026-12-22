package com.bootfather.core.framework.persistence;

import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

/**
 * 事务提交后动作调度工具。
 *
 * <p>为何不能在 {@code @Transactional} 方法体内部直接执行缓存失效广播或 SSE 实时推送：
 * 事务尚未 {@code COMMIT} 时向集群其他节点广播失效，对端回源会读到未提交旧快照并反向毒化缓存；
 * 若事务随后回滚，提前发出的 SSE 通知也会造成用户点开详情报 404。通过注册 {@link TransactionSynchronization#afterCommit()}
 * 保证仅在事务成功提交后执行副作用，在无活跃事务同步（如纯 Mockito 单元测试）时则直接同步执行。</p>
 */
public final class AfterCommitExecutor {

    private AfterCommitExecutor() {
    }

    /**
     * 若当前线程存在活跃事务同步则延后至 {@code afterCommit} 执行，否则立即同步执行。
     *
     * @param action 待执行动作
     */
    public static void runAfterCommit(Runnable action) {
        if (action == null) {
            return;
        }
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    action.run();
                }
            });
            return;
        }
        action.run();
    }
}
