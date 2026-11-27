package com.ruanzhu.doorhandle.module.detection.service.detection;

import com.ruanzhu.doorhandle.common.BusinessException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class UploadFoldersTest {
    @Test void independentOperatorAndLegacyPaths() {
        String run="12345678-1234-1234-1234-123456789abc";
        assertEquals("CDHC/主管/检测图片/SUP-0002/det_run/"+run+"/",
                UploadFolders.artifact(true,"SUP-0002",UploadFolders.DETECTION,"det_run",run));
        assertEquals("CDHC/员工/质检图片/DET-0001/det_run/"+run+"/",
                UploadFolders.artifact(false,"DET-0001",UploadFolders.REVIEW,"det_run",run));
        assertEquals("detection/old/Original/metadata.json",UploadFolders.metadataKey("detection/old/Original/images/"));
        assertThrows(IllegalArgumentException.class,()->UploadFolders.artifact(true,"SUP-0001",UploadFolders.REVIEW,"../det_run",run));
    }
    @Test void stableOwnerAndUniqueBatch() {
        String prefix = UploadFolders.batch("detection",false,"DET-0001","批次A","det_one");
        assertEquals("CDHC/员工/上传图片/DET-0001/批次A_det_one/images/", prefix);
        assertEquals("CDHC/员工/上传图片/DET-0001/批次A_det_one/metadata.json", UploadFolders.metadataKey(prefix));
        assertEquals(UploadFolders.metadataKey(prefix), UploadFolders.metadataKey(UploadFolders.originalDirectory(prefix)));
        assertNotEquals(UploadFolders.batch("detection",true,"SUP-0001","A","det_one"),
            UploadFolders.batch("detection",true,"SUP-0001","A","det_two"));
        assertThrows(BusinessException.class,()->UploadFolders.batch("detection",false,"../DET-0001","A","det_one"));
        assertThrows(BusinessException.class,()->UploadFolders.batch("detection",true,null,"A","det_one"));
        assertThrows(BusinessException.class,()->UploadFolders.batch("detection",false,"EMP-202602","A","det_one"));
    }
}
