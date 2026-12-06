package com.ruanzhu.doorhandle.module.detection.service.detection;

import com.ruanzhu.doorhandle.common.BusinessException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UploadFoldersTest {
    @Test void eachOperatorOwnsTheirStageAndOriginalMetadataRemainsReadable() {
        String prior="CDHC/员工/上传图片/DET-0001/批次A_det_one/";
        assertEquals(prior+"metadata.json",UploadFolders.metadataKey(prior+"images/"));
        assertEquals("DET-0001",UploadFolders.uploadEmployee(prior));
        String folder=UploadFolders.batch(true,"SUP-0002","SC-296");
        assertEquals("CDHC/主管/SUP-002/SC/SC-296/images/",folder);
        assertEquals("SUP-002",UploadFolders.uploadEmployee(folder));
        assertEquals("CDHC/主管/SUP-002/SC/SC-296/metadata.json",UploadFolders.metadataKey(folder));
        assertEquals("CDHC/员工/DET-001/JC/JC-312/",UploadFolders.detection(false,"DET-001","JC-312"));
        assertEquals("CDHC/主管/SUP-002/FJ/FJ-161/",UploadFolders.review(true,"SUP-002","FJ-161"));
        assertEquals("CDHC/员工/DET-001/JC/JC-161/",UploadFolders.detection(false,"DET-001","JC-161"));
        assertEquals("detection/old/Original/metadata.json",UploadFolders.metadataKey("detection/old/Original/images/"));
    }
    @Test void rejectsInvalidOwnerAndCrossStagePaths() {
        assertThrows(BusinessException.class,()->UploadFolders.batch(false,"../DET-001","SC-123"));
        assertThrows(BusinessException.class,()->UploadFolders.batch(false,"SUP-001","SC-123"));
        assertThrows(BusinessException.class,()->UploadFolders.batch(false,"DET-001","JC-123"));
        assertThrows(BusinessException.class,()->UploadFolders.metadataKey("CDHC/主管/SUP-002/FJ/FJ-001/images/"));
    }
}
