/*
 * Copyright (c) 2026, WSO2 LLC. (http://www.wso2.com).
 *
 * WSO2 LLC. licenses this file to you under the Apache License,
 * Version 2.0 (the "License"); you may not use this file except
 * in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing,
 * software distributed under the License is distributed on an
 * "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 * KIND, either express or implied.  See the License for the
 * specific language governing permissions and limitations
 * under the License.
 */

package org.wso2.carbon.event.output.adapter.core;

import org.slf4j.MDC;
import org.wso2.carbon.context.PrivilegedCarbonContext;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * A {@link ThreadPoolExecutor} that runs each task with the logging context (MDC) and the Carbon tenant context
 * of the thread that submitted it.
 * <p>
 * A pool creates its worker threads lazily, from whichever thread submits a task, and the logging MDC is an
 * inheritable thread local. Without this, a worker keeps the tenant id, tenant domain and correlation id of the
 * request that happened to create it for as long as it lives, and every task it runs afterwards is logged, and
 * has its diagnostic logs published, against that unrelated request's tenant.
 */
public class ContextAwareThreadPoolExecutor extends ThreadPoolExecutor {

    public ContextAwareThreadPoolExecutor(int corePoolSize, int maximumPoolSize, long keepAliveTime, TimeUnit unit,
                                          BlockingQueue<Runnable> workQueue) {

        super(corePoolSize, maximumPoolSize, keepAliveTime, unit, workQueue);
    }

    /**
     * Captures the submitting thread's context and runs the command with it. {@code submit} and {@code invokeAll}
     * go through this method too.
     *
     * @param command The task to run.
     */
    @Override
    public void execute(Runnable command) {

        super.execute(new ContextAwareRunnable(command));
    }

    /**
     * Wraps a task with the context captured on the submitting thread.
     */
    static final class ContextAwareRunnable implements Runnable {

        private final Runnable task;
        private final Map<String, String> mdcContext;
        private final int tenantId;
        private final String tenantDomain;

        ContextAwareRunnable(Runnable task) {

            this.task = Objects.requireNonNull(task);
            this.mdcContext = MDC.getCopyOfContextMap();
            PrivilegedCarbonContext carbonContext = PrivilegedCarbonContext.getThreadLocalCarbonContext();
            this.tenantId = carbonContext.getTenantId();
            this.tenantDomain = carbonContext.getTenantDomain();
        }

        @Override
        public void run() {

            Map<String, String> runnerMdcContext = MDC.getCopyOfContextMap();
            setMdcContext(mdcContext);
            PrivilegedCarbonContext.startTenantFlow();
            try {
                PrivilegedCarbonContext carbonContext = PrivilegedCarbonContext.getThreadLocalCarbonContext();
                carbonContext.setTenantId(tenantId);
                carbonContext.setTenantDomain(tenantDomain);
                task.run();
            } finally {
                PrivilegedCarbonContext.endTenantFlow();
                setMdcContext(runnerMdcContext);
            }
        }

        private static void setMdcContext(Map<String, String> context) {

            if (context == null || context.isEmpty()) {
                MDC.clear();
            } else {
                MDC.setContextMap(context);
            }
        }
    }
}
