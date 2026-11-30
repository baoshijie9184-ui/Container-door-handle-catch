package com.ruanzhu.doorhandle.contracts.agent;

import java.time.LocalDateTime;

/** 单体内原子分配门面；外部消息、上传和检测重试不属于此事务契约。 */
public interface DetectionAssignmentApi {
    record Command(String taskId, String qualityStation, String assignee, String dueAt, String assignmentRemark,
                   Long assigneeUserId,String assigneeRevision,
                   @com.fasterxml.jackson.annotation.JsonInclude(com.fasterxml.jackson.annotation.JsonInclude.Include.NON_NULL) String taskNumber) {
        public Command(String taskId,String qualityStation,String assignee,String dueAt,String remark,Long userId,String revision){this(taskId,qualityStation,assignee,dueAt,remark,userId,revision,null);}
        public Command(String taskId,String qualityStation,String assignee,String dueAt,String remark){this(taskId,qualityStation,assignee,dueAt,remark,null,null);}
    }
    record Values(String qualityStation, String assignee, String dueAt, String assignmentRemark, String flowStatus,
                  Long assigneeUserId,Long assignedByUserId,String assignedByName,Long assignmentRevision) {
        public Values(String station,String assignee,String due,String remark,String flow){this(station,assignee,due,remark,flow,null,null,null,null);}
    }
    record Preview(Command command, Values before, String resourceVersion) {}
    record Applied(String taskId, Values after) {}
    Preview preview(AgentActor actor, Command command);
    Applied apply(AgentActor actor, Command command, String expectedResourceVersion);

    /** A safe business-rule message which may be displayed by the Agent. */
    final class IndependentReviewerRequired extends IllegalArgumentException {
        public IndependentReviewerRequired(String reason) { super(reason); }
    }

    final class ResourceChanged extends IllegalStateException {
        public ResourceChanged() { super("任务已变化，请重新生成分配提议"); }
    }
}
