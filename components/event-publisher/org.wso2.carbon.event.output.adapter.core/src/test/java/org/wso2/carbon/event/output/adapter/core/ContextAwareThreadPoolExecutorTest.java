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
import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;
import org.wso2.carbon.base.CarbonBaseConstants;
import org.wso2.carbon.context.PrivilegedCarbonContext;

import java.nio.file.Paths;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

/**
 * Tests for {@link ContextAwareThreadPoolExecutor}.
 * <p>
 * Each case uses a pool with a single core thread. The first task is submitted from a thread carrying "tenant A"'s
 * context, so that thread creates the worker; the second is submitted with "tenant B"'s context and runs on the
 * same worker.
 */
public class ContextAwareThreadPoolExecutorTest {

    private static final String TENANT_ID = "tenantId";
    private static final String TENANT_DOMAIN = "tenantDomain";
    private static final String CORRELATION_ID = "Correlation-ID";

    private ExecutorService executor;

    @BeforeClass
    public void setUp() {

        System.setProperty(CarbonBaseConstants.CARBON_HOME,
                Paths.get(System.getProperty("user.dir"), "src", "test", "resources").toString());
    }

    @AfterMethod
    public void tearDown() {

        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
        MDC.clear();
    }

    @Test
    public void testPlainPoolKeepsWorkerCreatorMdc() throws Exception {

        // Control: shows the defect this executor fixes, and that the MDC is inheritable in this environment.
        executor = new ThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
        createWorkerFrom(mdc("101", "tenanta.com", "corr-A"));

        MDC.setContextMap(mdc("202", "tenantb.com", "corr-B"));
        Map<String, String> seen = executor.submit(ContextAwareThreadPoolExecutorTest::copyOfMdc).get();

        Assert.assertEquals(seen.get(TENANT_DOMAIN), "tenanta.com");
        Assert.assertEquals(seen.get(CORRELATION_ID), "corr-A");
    }

    @Test
    public void testTaskRunsWithSubmitterMdc() throws Exception {

        executor = newContextAwarePool();
        createWorkerFrom(mdc("101", "tenanta.com", "corr-A"));

        MDC.setContextMap(mdc("202", "tenantb.com", "corr-B"));
        Map<String, String> seen = executor.submit(ContextAwareThreadPoolExecutorTest::copyOfMdc).get();

        Assert.assertEquals(seen.get(TENANT_ID), "202");
        Assert.assertEquals(seen.get(TENANT_DOMAIN), "tenantb.com");
        Assert.assertEquals(seen.get(CORRELATION_ID), "corr-B");
    }

    @Test
    public void testTaskWithoutSubmitterMdcSeesNoStaleMdc() throws Exception {

        executor = newContextAwarePool();
        createWorkerFrom(mdc("101", "tenanta.com", "corr-A"));

        MDC.clear();
        Map<String, String> seen = executor.submit(ContextAwareThreadPoolExecutorTest::copyOfMdc).get();

        Assert.assertTrue(seen.isEmpty(), "Task inherited the worker creator's MDC: " + seen);
    }

    @Test
    public void testTaskRunsWithSubmitterTenantFlow() throws Exception {

        executor = newContextAwarePool();
        createWorkerFrom(mdc("101", "tenanta.com", "corr-A"));

        String[] seen;
        PrivilegedCarbonContext.startTenantFlow();
        try {
            PrivilegedCarbonContext.getThreadLocalCarbonContext().setTenantId(202);
            PrivilegedCarbonContext.getThreadLocalCarbonContext().setTenantDomain("tenantb.com");
            seen = executor.submit(() -> new String[]{
                    String.valueOf(PrivilegedCarbonContext.getThreadLocalCarbonContext().getTenantId()),
                    PrivilegedCarbonContext.getThreadLocalCarbonContext().getTenantDomain()}).get();
        } finally {
            PrivilegedCarbonContext.endTenantFlow();
        }

        Assert.assertEquals(seen[0], "202");
        Assert.assertEquals(seen[1], "tenantb.com");
    }

    @Test
    public void testRunnerContextIsRestoredAfterTask() {

        // A task run on the calling thread (e.g. by a caller-runs rejection policy) must not wipe that thread's MDC.
        MDC.setContextMap(mdc("202", "tenantb.com", "corr-B"));
        Runnable task = new ContextAwareThreadPoolExecutor.ContextAwareRunnable(() -> { });

        MDC.setContextMap(mdc("101", "tenanta.com", "corr-A"));
        task.run();

        Assert.assertEquals(copyOfMdc(), mdc("101", "tenanta.com", "corr-A"));
    }

    private static ExecutorService newContextAwarePool() {

        return new ContextAwareThreadPoolExecutor(1, 1, 0, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
    }

    /**
     * Submits a no-op task from a new thread carrying the given MDC, so that thread creates the pool's worker.
     */
    private void createWorkerFrom(Map<String, String> creatorMdc) throws Exception {

        Thread creator = new Thread(() -> {
            MDC.setContextMap(creatorMdc);
            try {
                executor.submit(() -> { }).get();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        creator.start();
        creator.join();
    }

    private static Map<String, String> mdc(String tenantId, String tenantDomain, String correlationId) {

        Map<String, String> context = new HashMap<>();
        context.put(TENANT_ID, tenantId);
        context.put(TENANT_DOMAIN, tenantDomain);
        context.put(CORRELATION_ID, correlationId);
        return context;
    }

    private static Map<String, String> copyOfMdc() {

        Map<String, String> context = MDC.getCopyOfContextMap();
        return context == null ? new HashMap<>() : context;
    }
}
