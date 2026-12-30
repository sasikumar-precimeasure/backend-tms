package com.tmsbackend.infrastructure.web.controller;

import com.tmsbackend.application.usecase.DeviceEventLogUseCase;
import com.tmsbackend.application.usecase.GetDataLogUseCase;
import com.tmsbackend.domain.model.DeviceEventEntry;
import com.tmsbackend.domain.model.PagedResult;
import com.tmsbackend.infrastructure.web.CurrentUserResolver;
import com.tmsbackend.infrastructure.web.PermissionGuard;
import com.tmsbackend.infrastructure.web.dto.DataLogDto;
import com.tmsbackend.infrastructure.web.dto.DeviceEventDto;
import io.swagger.v3.oas.annotations.security.SecurityRequirement;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.List;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

// Event Log. POST /batch is called by the Modbus gateway service with its
// ingest key (IngestKeyAuthenticationFilter) whenever it has detected
// on/off changes; the GET endpoints back the Event Log screen and are gated
// on the "Event Log" permission menu (V8__device_events.sql).
@RestController
@RequestMapping("/tms/api/device-events")
public class DeviceEventController {
    private static final String MENU = "Event Log";

    private final DeviceEventLogUseCase deviceEventLogUseCase;
    private final GetDataLogUseCase getDataLogUseCase;
    private final CurrentUserResolver currentUserResolver;
    private final PermissionGuard permissionGuard;

    public DeviceEventController(
            DeviceEventLogUseCase deviceEventLogUseCase,
            GetDataLogUseCase getDataLogUseCase,
            CurrentUserResolver currentUserResolver,
            PermissionGuard permissionGuard) {
        this.deviceEventLogUseCase = deviceEventLogUseCase;
        this.getDataLogUseCase = getDataLogUseCase;
        this.currentUserResolver = currentUserResolver;
        this.permissionGuard = permissionGuard;
    }

    @SecurityRequirement(name = "ingestKey")
    @PostMapping("/batch")
    public DeviceEventDto.BatchResponse batch(@RequestBody DeviceEventDto.BatchRequest request) {
        DeviceEventLogUseCase.RecordResult result = deviceEventLogUseCase.record(request.toDomain());
        return new DeviceEventDto.BatchResponse(result.stored(), result.skipped());
    }

    // Same transformer -> device list as Data Log's, gated on "Event Log".
    @GetMapping("/topology")
    public List<DataLogDto.TopologyDto> topology() {
        permissionGuard.requireRead(currentUserResolver.requireUserId(), MENU);
        return getDataLogUseCase.listTopology().stream().map(DataLogDto.TopologyDto::from).toList();
    }

    @GetMapping
    public DataLogDto.PagedDto<DeviceEventDto.EventRow> list(
            @RequestParam(required = false) String transformerId,
            @RequestParam(required = false) String deviceId,
            @RequestParam Instant from,
            @RequestParam Instant to,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "50") int pageSize) {
        permissionGuard.requireRead(currentUserResolver.requireUserId(), MENU);
        PagedResult<DeviceEventEntry> result = deviceEventLogUseCase.page(transformerId, deviceId, from, to, page, pageSize);
        return DataLogDto.PagedDto.from(result, DeviceEventDto.EventRow::from);
    }

    @GetMapping("/export")
    public ResponseEntity<byte[]> export(
            @RequestParam(required = false) String transformerId,
            @RequestParam(required = false) String deviceId,
            @RequestParam Instant from,
            @RequestParam Instant to) {
        permissionGuard.requireRead(currentUserResolver.requireUserId(), MENU);
        List<DeviceEventEntry> rows = deviceEventLogUseCase.export(transformerId, deviceId, from, to);
        String[] headers = {"Time (UTC)", "Transformer", "Device", "Event", "State"};
        try (XSSFWorkbook workbook = new XSSFWorkbook()) {
            Sheet sheet = workbook.createSheet("Event Log");
            Row headerRow = sheet.createRow(0);
            for (int i = 0; i < headers.length; i++) {
                headerRow.createCell(i).setCellValue(headers[i]);
            }
            int rowIndex = 1;
            for (DeviceEventEntry e : rows) {
                Row row = sheet.createRow(rowIndex++);
                row.createCell(0).setCellValue(e.occurredAt().toString());
                row.createCell(1).setCellValue(e.transformerName());
                row.createCell(2).setCellValue(e.deviceName());
                row.createCell(3).setCellValue(e.label());
                row.createCell(4).setCellValue(e.state());
            }
            for (int i = 0; i < headers.length; i++) {
                sheet.autoSizeColumn(i);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            workbook.write(out);
            HttpHeaders responseHeaders = new HttpHeaders();
            responseHeaders.setContentType(
                    MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"));
            responseHeaders.setContentDispositionFormData("attachment", "event-log.xlsx");
            return ResponseEntity.ok().headers(responseHeaders).body(out.toByteArray());
        } catch (IOException e) {
            throw new RuntimeException("Failed to generate export workbook", e);
        }
    }
}
