package com.ruanzhu.doorhandle.module.detection.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruanzhu.doorhandle.module.detection.entity.DetectionTask;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Param;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;
import com.ruanzhu.doorhandle.common.BusinessException;

@Mapper
public interface DetectionTaskMapper extends BaseMapper<DetectionTask> {
    @Select("SELECT EXISTS(SELECT 1 FROM device_management WHERE device_type='IMAGE_CAPTURE' AND device_code=#{code})")
    boolean hasCaptureDevice(String code);

    @Select("SELECT * FROM detection_task WHERE task_type='BATCH' AND BINARY upload_number=BINARY #{uploadNumber} LIMIT 1 FOR UPDATE")
    DetectionTask selectBatchByUploadNumberForUpdate(@Param("uploadNumber") String uploadNumber);

    default void requireCaptureDevice(String code) {
        if (code == null || !code.matches("CAM-(?!000)[0-9]{3}") || !hasCaptureDevice(code)) {
            throw new BusinessException(400, "请选择已登记的采集设备编号（例如 CAM-001）");
        }
    }

    @Update("""
            UPDATE detection_work_unit SET status=#{status},completed_at=#{finished},completed_count=#{count}
            WHERE work_unit_id=#{taskId} AND strategy='OSS_FOLDER' AND status='PROCESSING'
            """)
    int finishFolderAssignment(@Param("taskId") String taskId,@Param("status") String status,
                               @Param("count") int count,@Param("finished") java.time.LocalDateTime finished);

    @Update("""
            UPDATE detection_work_unit SET status='PROCESSING',submitted_at=#{started},completed_at=NULL,completed_count=0,version=version+1
            WHERE work_unit_id=#{taskId} AND strategy='OSS_FOLDER' AND status IN ('PROCESSING','COMPLETED','FAILED')
            """)
    int beginFolderRecheck(@Param("taskId") String taskId,@Param("started") java.time.LocalDateTime started);

    @Update("""
            UPDATE detection_task SET assignee_user_id=#{recipientId},assignee_identity_name=#{recipientName},
               assigned_by_user_id=#{supervisorId},assigned_by_identity_name=#{supervisorName},updated_at=updated_at
            WHERE task_id=#{taskId} AND BINARY assignee=BINARY #{recipientName}
            """)
    int bindQualityAssignment(@Param("taskId") String taskId,@Param("recipientId") long recipientId,
            @Param("recipientName") String recipientName,@Param("supervisorId") long supervisorId,
            @Param("supervisorName") String supervisorName);

    @Update("UPDATE detection_task SET claim_candidate_ids=NULL WHERE task_id=#{taskId}")
    int clearClaimCandidates(@Param("taskId") String taskId);

    /** Explicit NULLs: updateById otherwise preserves the previous disposition and its operator. */
    @Update("UPDATE detection_task SET disposition_status=NULL,disposition_action=NULL,disposition_remark=NULL,disposition_operator=NULL,disposed_at=NULL WHERE task_id=#{taskId} AND flow_status IN ('RECHECK_REQUIRED','PENDING_REVIEW')")
    int clearDispositionForRework(@Param("taskId") String taskId);

    /** updateById ignores nulls by default, so resetting a retry must explicitly clear old results. */
    @Update("""
            UPDATE detection_task SET status='UPLOADED',stage='UPLOADED',flow_status='PENDING_DETECTION',
            processed_images=0,successful_images=0,failed_images=0,
            result_oss_prefix=NULL,result_json_oss_key=NULL,preview_image_keys_json=NULL,statistics_json=NULL,
            defect_evidence_json=NULL,defect_count=0,primary_defect_type=NULL,max_defect_severity=NULL,error_message=NULL,
            review_annotations_json=NULL,review_status='PENDING',review_conclusion=NULL,severity_level=NULL,confirmed_defect_count=0,false_positive_count=0,
            review_remark=NULL,reviewer=NULL,reviewed_at=NULL,
            assignee=NULL,assignee_user_id=NULL,assignee_identity_name=NULL,assigned_at=NULL,
            assigned_by_user_id=NULL,assigned_by_identity_name=NULL,assigned_to_revision=NULL,
            claim_candidate_ids=NULL,assignment_identity_revision=assignment_identity_revision+1,
            disposition_status='PENDING',disposition_action=NULL,disposition_remark=NULL,disposition_operator=NULL,disposed_at=NULL,
            recheck_required=#{task.recheckRequired},started_at=NULL,finished_at=NULL,last_finished_event_id=NULL,
            dispatch_id=#{task.dispatchId},updated_at=#{task.updatedAt}
            WHERE task_id=#{task.taskId}
            """)
    int resetForRetry(@Param("task") DetectionTask task);

    @Update("""
            UPDATE detection_task
            SET original_image_keys_json = #{task.originalImageKeysJson},
                model_id = #{task.modelId},
                model_version = #{task.modelVersion},
                threshold = #{task.threshold},
                total_images = #{task.totalImages},
                status = 'UPLOADED',
                stage = 'UPLOADED',
                flow_status = 'PENDING_DETECTION',
                dispatch_id = #{task.dispatchId},
                last_finished_event_id = NULL,
                error_message = NULL,
                updated_at = #{task.updatedAt}
            WHERE task_id = #{task.taskId}
              AND status IN ('UPLOADING', 'FAILED')
            """)
    int claimUploaded(@Param("task") DetectionTask task);
}
