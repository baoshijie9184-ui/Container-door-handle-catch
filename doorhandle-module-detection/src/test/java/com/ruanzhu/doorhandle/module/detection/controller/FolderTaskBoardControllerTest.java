package com.ruanzhu.doorhandle.module.detection.controller;

import com.ruanzhu.doorhandle.common.GlobalExceptionHandler;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeAccountNumbers;
import com.ruanzhu.doorhandle.contracts.organization.EmployeeNumberDirectory;
import com.ruanzhu.doorhandle.contracts.security.BusinessUserDirectory;
import com.ruanzhu.doorhandle.module.detection.security.DetectionTaskAccessPolicy;
import com.ruanzhu.doorhandle.module.detection.service.DetectionUploadApproval;
import com.ruanzhu.doorhandle.module.detection.service.FolderTaskBoard;
import com.ruanzhu.doorhandle.module.system.controller.ResultHttpStatusAdvice;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.jdbc.core.namedparam.SqlParameterSource;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import java.util.Map;

import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@ExtendWith(MockitoExtension.class)
class FolderTaskBoardControllerTest {
    @Mock BusinessUserDirectory users;
    @Mock DetectionTaskAccessPolicy access;
    @Mock NamedParameterJdbcTemplate db;
    @Mock EmployeeAccountNumbers staff;
    @Mock EmployeeNumberDirectory personnel;
    @Mock DetectionUploadApproval approval;
    @InjectMocks FolderTaskBoard board;

    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void awaitingDispatchRequiresSupervisorRegardlessOfMutationMode(boolean mutations) throws Exception {
        var builder = MockMvcBuilders.standaloneSetup(new FolderTaskBoardController(board, approval));
        var global = new GlobalExceptionHandler();
        var http = (mutations ? builder.setControllerAdvice(global, new ResultHttpStatusAdvice())
                : builder.setControllerAdvice(global)).build();
        when(users.authenticated()).thenReturn(new BusinessUserDirectory.Identity(2L, "DET-001", false),
                new BusinessUserDirectory.Identity(1L, "SUP-001", true));
        var request = get("/api/detection/board/uploads").param("scope", "team").param("awaitingDispatch", "true");
        http.perform(request).andExpect(status().isForbidden()).andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.code").value(403)).andExpect(jsonPath("$.message").value("仅主管可查看待派文件夹"))
                .andExpect(jsonPath("$.data").doesNotExist());
        verifyNoInteractions(db, access);

        when(access.currentSqlScope("t.")).thenReturn(new DetectionTaskAccessPolicy.SqlScope("1=1", Map.of()));
        when(db.queryForObject(anyString(), any(SqlParameterSource.class), eq(Long.class))).thenReturn(0L);
        http.perform(request).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200))
                .andExpect(jsonPath("$.data.total").value(0)).andExpect(jsonPath("$.data.items").isArray());
    }

    @org.junit.jupiter.api.Test
    void boardAndUploadsDefaultToFiveItemsPerPage() throws Exception {
        var mockedBoard = mock(FolderTaskBoard.class);
        when(mockedBoard.list(isNull(), isNull(), isNull(), eq(false), eq(false), isNull(), isNull(), isNull(), eq(1), eq(5)))
                .thenReturn(new FolderTaskBoard.PageRows(0L, java.util.List.of()));
        when(mockedBoard.uploads(isNull(), isNull(), isNull(), isNull(), eq(false), isNull(), eq(1), eq(5)))
                .thenReturn(new FolderTaskBoard.PageRows(0L, java.util.List.of()));
        var http = MockMvcBuilders.standaloneSetup(new FolderTaskBoardController(mockedBoard, approval)).build();
        http.perform(get("/api/detection/board")).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        http.perform(get("/api/detection/board/uploads")).andExpect(status().isOk()).andExpect(jsonPath("$.code").value(200));
        verify(mockedBoard).list(isNull(), isNull(), isNull(), eq(false), eq(false), isNull(), isNull(), isNull(), eq(1), eq(5));
        verify(mockedBoard).uploads(isNull(), isNull(), isNull(), isNull(), eq(false), isNull(), eq(1), eq(5));
    }

    @org.junit.jupiter.api.Test
    void boardPassesMineOnlyFlagForPersonalTasks() throws Exception {
        var mockedBoard = mock(FolderTaskBoard.class);
        when(mockedBoard.list(isNull(), isNull(), isNull(), eq(false), eq(false), isNull(), isNull(), isNull(), eq(true), eq(1), eq(5)))
                .thenReturn(new FolderTaskBoard.PageRows(0L, java.util.List.of()));
        var http = MockMvcBuilders.standaloneSetup(new FolderTaskBoardController(mockedBoard, approval)).build();
        http.perform(get("/api/detection/board").param("mineOnly", "true"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.code").value(200));
        verify(mockedBoard).list(isNull(), isNull(), isNull(), eq(false), eq(false), isNull(), isNull(), isNull(), eq(true), eq(1), eq(5));
    }
}
