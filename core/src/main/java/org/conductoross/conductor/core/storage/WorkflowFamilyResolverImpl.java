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

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

import com.netflix.conductor.dao.ExecutionDAO;
import com.netflix.conductor.model.WorkflowModel;

@Component
@ConditionalOnProperty(name = "conductor.file-storage.enabled", havingValue = "true")
public class WorkflowFamilyResolverImpl implements WorkflowFamilyResolver {

    private final ExecutionDAO executionDAO;

    public WorkflowFamilyResolverImpl(ExecutionDAO executionDAO) {
        this.executionDAO = executionDAO;
    }

    @Override
    public Set<String> getFamily(String workflowId) {
        Set<String> family = new HashSet<>();
        collectAncestors(workflowId, family);
        if (executionDAO.canSearchAcrossWorkflows()) {
            collectDescendants(workflowId, family);
        }
        return family;
    }

    private void collectAncestors(String workflowId, Set<String> visited) {
        if (workflowId == null || visited.contains(workflowId)) return;
        WorkflowModel workflow = executionDAO.getWorkflow(workflowId, false);
        if (workflow == null) return;
        visited.add(workflowId);
        if (workflow.getParentWorkflowId() != null) {
            collectAncestors(workflow.getParentWorkflowId(), visited);
        }
    }

    private void collectDescendants(String workflowId, Set<String> visited) {
        if (workflowId == null) return;
        List<WorkflowModel> children = executionDAO.getWorkflowsByParentId(workflowId);
        for (WorkflowModel child : children) {
            if (!visited.contains(child.getWorkflowId())) {
                visited.add(child.getWorkflowId());
                collectDescendants(child.getWorkflowId(), visited);
            }
        }
    }
}
