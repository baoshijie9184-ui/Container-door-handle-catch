package com.ruanzhu.doorhandle.contracts.detection;

/**
 * 资源域外勤采集派单与检修域上传批次（SC）之间的交接契约。
 *
 * <p>采集派单归资源域（设备与人员）管理；检修域只通过本接口在建批事务内认领派单并在上传完成后登记，
 * 不直接依赖资源域实现类。</p>
 */
public interface CollectionUploadRegister {

    /** 在建批事务内认领已完成的采集派单，返回对应的上传批次编号。 */
    String claim(String collection, String collector, String device, String city);

    /** 整批清单核验或可信传输完成后登记采集上传完成。 */
    void complete(long taskId, String upload);
}
