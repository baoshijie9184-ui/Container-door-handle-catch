package com.ruanzhu.doorhandle.module.device.mapper;

import com.baomidou.mybatisplus.core.mapper.BaseMapper;
import com.ruanzhu.doorhandle.module.device.entity.Device;
import org.apache.ibatis.annotations.*;

import java.util.List;

/**
 * 设备Mapper接口
 */
@Mapper
public interface DeviceMapper extends BaseMapper<Device> {

    String NUMBER_JOIN = " LEFT JOIN runtime_state n ON n.namespace='CAPTURE_DEVICE_NUMBER' AND n.owner_id=d.id AND n.scope_key='' ";
    String LEGACY_CODE = "(SELECT n.payload_json->>'$.legacyDeviceCode' FROM runtime_state n WHERE n.namespace='CAPTURE_DEVICE_NUMBER' "
            + "AND n.owner_id=device_management.id AND n.scope_key='')";

    /** Hold a new usage reference against concurrent device deletion until the write commits. */
    @Select("SELECT * FROM device_management WHERE id = #{id} AND device_type = 'IMAGE_CAPTURE' FOR SHARE")
    Device selectForUsageReference(Long id);

    @Select("SELECT * FROM device_management WHERE id = #{id} AND device_type = 'IMAGE_CAPTURE' FOR UPDATE")
    Device selectForUsageUpdate(Long id);
    
    /**
     * 根据员工ID查询分配给该员工的设备列表
     * @param employeeId 员工ID
     * @return 设备列表
     */
    @Select("SELECT d.* FROM device_management d WHERE d.employee_id = #{employeeId} AND d.device_type = 'IMAGE_CAPTURE'")
    List<Device> findByEmployeeId(Long employeeId);
    
    @Select("SELECT EXISTS(SELECT 1 FROM runtime_state n WHERE n.namespace='CAPTURE_DEVICE_NUMBER' AND n.scope_key='' "
            + "AND (n.current_ref COLLATE utf8mb4_unicode_ci=#{deviceCode} OR n.payload_json->>'$.legacyDeviceCode' COLLATE utf8mb4_unicode_ci=#{deviceCode}) "
            + "AND (#{excludeId,jdbcType=BIGINT} IS NULL OR n.owner_id<>#{excludeId,jdbcType=BIGINT}))")
    boolean numberExists(@Param("deviceCode") String deviceCode, @Param("excludeId") Long excludeId);

    @Select("SELECT d.* FROM device_management d WHERE d.device_type='IMAGE_CAPTURE' AND "
            + "(d.device_code=#{deviceCode} OR EXISTS (SELECT 1 FROM runtime_state n WHERE n.namespace='CAPTURE_DEVICE_NUMBER' "
            + "AND n.owner_id=d.id AND n.scope_key='' AND n.payload_json->>'$.legacyDeviceCode' COLLATE utf8mb4_unicode_ci=#{deviceCode})) FOR UPDATE")
    Device findByDeviceCodeForUpdate(String deviceCode);
    
    /**
     * 更新设备的员工ID
     * @param deviceId 设备ID
     * @param employeeId 员工ID（可为null，表示解除分配）
     * @return 受影响的行数
     */
    @Update("UPDATE device_management SET employee_id = #{employeeId}, status = CASE WHEN #{employeeId} IS NULL THEN 'IDLE' ELSE 'IN_USE' END WHERE id = #{deviceId}")
    int updateEmployeeId(@Param("deviceId") Long deviceId, @Param("employeeId") Long employeeId);
    
    /**
     * 解除员工关联的所有设备
     * @param employeeId 员工ID
     * @return 受影响的行数
     */
    @Update("UPDATE device_management SET employee_id = NULL, status = 'IDLE' WHERE employee_id = #{employeeId}")
    int removeEmployeeFromDevices(Long employeeId);
    
    /**
     * 查询设备详情，包括关联的员工信息
     * @param id 设备ID
     * @return 设备详情
     */
    @Select("SELECT d.*, n.payload_json->>'$.legacyDeviceCode' AS legacy_device_code, e.name as employee_name, e.employee_number, e.employee_type FROM device_management d" + NUMBER_JOIN + "LEFT JOIN employee e ON d.employee_id = e.id WHERE d.id = #{id} AND d.device_type = 'IMAGE_CAPTURE'")
    @Results({
        @Result(property = "id", column = "id"),
        @Result(property = "employeeId", column = "employee_id"),
        @Result(property = "employee", column = "employee_id", one = @One(select = "com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper.selectById"))
    })
    Device getDeviceWithEmployee(Long id);

    /**
     * 获取所有设备列表，包括关联的员工信息
     * @return 设备列表
     */
    @Select("SELECT d.*, e.name as employee_name, e.employee_number FROM device_management d LEFT JOIN employee e ON d.employee_id = e.id WHERE d.device_type = 'IMAGE_CAPTURE'")
    @Results({
        @Result(property = "id", column = "id"),
        @Result(property = "employeeId", column = "employee_id"),
        @Result(property = "employee", column = "employee_id", one = @One(select = "com.ruanzhu.doorhandle.module.device.mapper.EmployeeMapper.selectById"))
    })
    List<Device> findAllWithEmployee();
}
