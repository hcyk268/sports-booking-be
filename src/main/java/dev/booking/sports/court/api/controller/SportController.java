package dev.booking.sports.court.api.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import dev.booking.sports.court.api.dto.request.CreateSportRequest;
import dev.booking.sports.court.api.dto.request.UpdateSportRequest;
import dev.booking.sports.court.api.dto.response.SportResponse;
import dev.booking.sports.court.application.SportService;
import dev.booking.sports.court.domain.enums.SportStatus;
import dev.booking.sports.shared.api.ApiResponse;
import dev.booking.sports.shared.upload.UploadContracts.ReadAccess;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
@Tag(name = "Sport")
public class SportController {

    private final SportService sports;

    @GetMapping("/sports")
    public ApiResponse<List<SportResponse>> getSports(HttpServletRequest request) {
        return ApiResponse.success(sports.getSports(), request.getRequestURI());
    }

    @GetMapping("/sports/{id}")
    public ApiResponse<SportResponse> getSport(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.success(sports.getSport(id, false), request.getRequestURI());
    }

    @GetMapping("/sports/{id}/image/{imageId}")
    public ResponseEntity<Void> publicImage(@PathVariable UUID id, @PathVariable UUID imageId) {
        return ResponseEntity.status(HttpStatus.FOUND).cacheControl(CacheControl.noStore())
                .location(sports.readImage(id, imageId, false)).build();
    }

    @GetMapping("/admin/sports")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<List<SportResponse>> listManaged(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) SportStatus status,
            HttpServletRequest request) {
        return ApiResponse.success(sports.listManaged(keyword, status), request.getRequestURI());
    }

    @GetMapping("/admin/sports/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<SportResponse> getManaged(@PathVariable UUID id, HttpServletRequest request) {
        return ApiResponse.success(sports.getSport(id, true), request.getRequestURI());
    }

    @GetMapping("/admin/sports/{id}/image/{imageId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ApiResponse<ReadAccess>> managedImage(
            @PathVariable UUID id, @PathVariable UUID imageId, HttpServletRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(
                ApiResponse.success(new ReadAccess(sports.readImage(id, imageId, true)), request.getRequestURI()));
    }

    @PostMapping("/sports")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<SportResponse> create(@Valid @RequestBody CreateSportRequest body,
            HttpServletRequest request) {
        return ApiResponse.success(sports.create(body), request.getRequestURI());
    }

    @PatchMapping("/sports/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ApiResponse<SportResponse> update(@PathVariable UUID id,
            @AuthenticationPrincipal(expression = "userId()") UUID actor,
            @Valid @RequestBody UpdateSportRequest body, HttpServletRequest request) {
        return ApiResponse.success(sports.update(id, actor, body), request.getRequestURI());
    }

    @DeleteMapping("/sports/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize("hasRole('ADMIN')")
    public void delete(@PathVariable UUID id) {
        sports.delete(id);
    }
}
