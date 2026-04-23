/*
 * Copyright 2026 Conductor Authors.
 * <p>
 * Licensed under the Apache License, Version 2.0 (the "License"); you may not use this file except in compliance with
 * the License. You may obtain a copy of the License at
 * <p>
 * http://www.apache.org/licenses/LICENSE-2.0
 * <p>
 * Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on
 * an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the
 * specific language governing permissions and limitations under the License.
 */
package org.conductoross.conductor.core.storage;

import java.util.List;
import java.util.Set;

import org.junit.Before;
import org.junit.Test;

import com.netflix.conductor.dao.ExecutionDAO;
import com.netflix.conductor.model.WorkflowModel;

import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

public class WorkflowFamilyResolverTest {

    private ExecutionDAO executionDAO;
    private WorkflowFamilyResolverImpl resolver;

    @Before
    public void setUp() {
        executionDAO = mock(ExecutionDAO.class);
        when(executionDAO.canSearchAcrossWorkflows()).thenReturn(true);
        resolver = new WorkflowFamilyResolverImpl(executionDAO);
    }

    @Test
    public void testNullWorkflowIdReturnsEmptySet() {
        Set<String> family = resolver.getFamily(null);
        assertTrue(family.isEmpty());
    }

    @Test
    public void testWorkflowNotFoundReturnsEmptySet() {
        when(executionDAO.getWorkflow("missing", false)).thenReturn(null);
        when(executionDAO.getWorkflowsByParentId("missing")).thenReturn(List.of());

        Set<String> family = resolver.getFamily("missing");
        assertTrue(family.isEmpty());
    }

    @Test
    public void testSingleWorkflowNoParentNoChildren() {
        WorkflowModel wf = workflow("wf-a", null);
        when(executionDAO.getWorkflow("wf-a", false)).thenReturn(wf);
        when(executionDAO.getWorkflowsByParentId("wf-a")).thenReturn(List.of());

        Set<String> family = resolver.getFamily("wf-a");
        assertEquals(Set.of("wf-a"), family);
    }

    @Test
    public void testWorkflowWithParent() {
        WorkflowModel child = workflow("wf-child", "wf-parent");
        WorkflowModel parent = workflow("wf-parent", null);
        when(executionDAO.getWorkflow("wf-child", false)).thenReturn(child);
        when(executionDAO.getWorkflow("wf-parent", false)).thenReturn(parent);
        when(executionDAO.getWorkflowsByParentId("wf-child")).thenReturn(List.of());
        when(executionDAO.getWorkflowsByParentId("wf-parent")).thenReturn(List.of());

        Set<String> family = resolver.getFamily("wf-child");
        assertEquals(Set.of("wf-child", "wf-parent"), family);
    }

    @Test
    public void testWorkflowWithGrandparent() {
        WorkflowModel grandchild = workflow("wf-gc", "wf-child");
        WorkflowModel child = workflow("wf-child", "wf-parent");
        WorkflowModel parent = workflow("wf-parent", null);
        when(executionDAO.getWorkflow("wf-gc", false)).thenReturn(grandchild);
        when(executionDAO.getWorkflow("wf-child", false)).thenReturn(child);
        when(executionDAO.getWorkflow("wf-parent", false)).thenReturn(parent);
        when(executionDAO.getWorkflowsByParentId("wf-gc")).thenReturn(List.of());

        Set<String> family = resolver.getFamily("wf-gc");
        assertEquals(Set.of("wf-gc", "wf-child", "wf-parent"), family);
    }

    @Test
    public void testWorkflowWithTwoChildren() {
        WorkflowModel parent = workflow("wf-parent", null);
        WorkflowModel child1 = workflow("wf-c1", "wf-parent");
        WorkflowModel child2 = workflow("wf-c2", "wf-parent");
        when(executionDAO.getWorkflow("wf-parent", false)).thenReturn(parent);
        when(executionDAO.getWorkflowsByParentId("wf-parent")).thenReturn(List.of(child1, child2));
        when(executionDAO.getWorkflowsByParentId("wf-c1")).thenReturn(List.of());
        when(executionDAO.getWorkflowsByParentId("wf-c2")).thenReturn(List.of());

        Set<String> family = resolver.getFamily("wf-parent");
        assertEquals(Set.of("wf-parent", "wf-c1", "wf-c2"), family);
    }

    @Test
    public void testWorkflowWithGrandchildren() {
        WorkflowModel parent = workflow("wf-parent", null);
        WorkflowModel child = workflow("wf-child", "wf-parent");
        WorkflowModel grandchild = workflow("wf-gc", "wf-child");
        when(executionDAO.getWorkflow("wf-parent", false)).thenReturn(parent);
        when(executionDAO.getWorkflowsByParentId("wf-parent")).thenReturn(List.of(child));
        when(executionDAO.getWorkflowsByParentId("wf-child")).thenReturn(List.of(grandchild));
        when(executionDAO.getWorkflowsByParentId("wf-gc")).thenReturn(List.of());

        Set<String> family = resolver.getFamily("wf-parent");
        assertEquals(Set.of("wf-parent", "wf-child", "wf-gc"), family);
    }

    @Test
    public void testDescendantsSkippedWhenCannotSearchAcrossWorkflows() {
        when(executionDAO.canSearchAcrossWorkflows()).thenReturn(false);
        WorkflowModel wf = workflow("wf-a", null);
        when(executionDAO.getWorkflow("wf-a", false)).thenReturn(wf);

        Set<String> family = resolver.getFamily("wf-a");
        assertEquals(Set.of("wf-a"), family);
        verify(executionDAO, never()).getWorkflowsByParentId(any());
    }

    private static WorkflowModel workflow(String id, String parentId) {
        WorkflowModel wf = new WorkflowModel();
        wf.setWorkflowId(id);
        wf.setParentWorkflowId(parentId);
        return wf;
    }
}
