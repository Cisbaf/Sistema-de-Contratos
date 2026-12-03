package contratos.api;

import contratos.api.dto.Contract.ContractCloseRequest;
import contratos.api.dto.Contract.ContractRequest;
import contratos.api.dto.Contract.ContractResponse;
import contratos.api.dto.Contract.ContractTimelineEvent;
import contratos.api.dto.InterestEmail.InterestEmailConfirmResponse;
import contratos.api.dto.InterestEmail.InterestEmailPreviewResponse;
import contratos.api.dto.TechnicalOpinion.TextPayload;
import contratos.domain.AppUser;
import contratos.service.ContractAmendmentService;
import contratos.service.ContractClosureService;
import contratos.service.ContractService;
import contratos.service.ContractTimelineService;
import contratos.service.InterestEmailConfirmationService;
import contratos.service.SupplierMaskService;
import contratos.service.TechnicalOpinionService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.security.Principal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/contracts")
public class ContractController {
    private final ContractService service;
    private final ContractAmendmentService amendmentService;
    private final ContractClosureService closureService;
    private final ContractTimelineService timelineService;
    private final InterestEmailConfirmationService confirmationService;
    private final TechnicalOpinionService technicalOpinionService;
    private final SupplierMaskService supplierMaskService;

    @GetMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'CONTROLE_INTERNO')")
    public ResponseEntity<List<ContractResponse>> getAll() {
        return ResponseEntity.ok(service.findAll());
    }

    @GetMapping("/mine")
    @PreAuthorize("hasRole('FISCAL')")
    public ResponseEntity<List<ContractResponse>> getMine(Principal principal) {
        return ResponseEntity.ok(service.findMine(principal.getName()));
    }

    @GetMapping("/{id}")
    @PreAuthorize("@contractAuthorization.canRead(#id, authentication)")
    public ResponseEntity<ContractResponse> getById(@PathVariable Long id) {
        return ResponseEntity.ok(service.findById(id));
    }

    /** Linha do tempo do contrato (status, documentos gerados e anexos), do mais recente para o mais antigo. */
    @GetMapping("/{id}/timeline")
    @PreAuthorize("@contractAuthorization.canRead(#id, authentication)")
    public ResponseEntity<List<ContractTimelineEvent>> timeline(@PathVariable Long id) {
        return ResponseEntity.ok(timelineService.timeline(id));
    }

    @PostMapping
    @PreAuthorize("hasAnyRole('ADMIN', 'CONTROLE_INTERNO')")
    public ResponseEntity<ContractResponse> create(@RequestBody @Valid ContractRequest request, Authentication authentication) {
        AppUser actor = (AppUser) authentication.getPrincipal();
        return ResponseEntity.ok(service.create(request, actor));
    }

    @PreAuthorize("@contractAuthorization.isAssignedFiscal(#id, authentication)")
    @PostMapping("{id}/interest-email/confirm")
    public ResponseEntity<InterestEmailConfirmResponse> confirmInterestEmail(@PathVariable Long id, Principal principal) {
        var message = confirmationService.confirm(id, principal.getName());
        return ResponseEntity.ok(new InterestEmailConfirmResponse(message));
    }

    @GetMapping("/{id}/interest-email/preview")
    @PreAuthorize("@contractAuthorization.canRead(#id, authentication)")
    public ResponseEntity<InterestEmailPreviewResponse> previewInterestEmail(@PathVariable Long id) {
        var content = confirmationService.previewInterestEmail(id);
        return ResponseEntity.ok(new InterestEmailPreviewResponse(content));
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN', 'CONTROLE_INTERNO')")
    public ResponseEntity<ContractResponse> update(@PathVariable Long id, @RequestBody @Valid ContractRequest request, Authentication authentication) {
        AppUser actor = (AppUser) authentication.getPrincipal();

        return ResponseEntity.ok(service.update(id, request, actor));
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> delete(@PathVariable Long id, Authentication authentication) {
        AppUser actor = (AppUser) authentication.getPrincipal();
        service.delete(id, actor);
        return ResponseEntity.noContent().build();
    }

    /** ENC-10: encerra o contrato (data e motivo). Mesmos perfis do Termo Aditivo. */
    @PostMapping("/{id}/close")
    @PreAuthorize("@contractAuthorization.isAdminControle(authentication)")
    public ResponseEntity<ContractResponse> close(@PathVariable Long id, @RequestBody @Valid ContractCloseRequest request,
                                                  Authentication authentication) {
        return ResponseEntity.ok(closureService.close(id, request, (AppUser) authentication.getPrincipal()));
    }

    /** ENC-10: reabre um contrato encerrado. Só o Administrador. */
    @PostMapping("/{id}/reopen")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ContractResponse> reopen(@PathVariable Long id, Authentication authentication) {
        return ResponseEntity.ok(closureService.reopen(id, (AppUser) authentication.getPrincipal()));
    }

    @PostMapping(value = "/{id}/amendments", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@contractAuthorization.isAdminControle(authentication)")
    public ResponseEntity<ContractResponse> registerAmendment(
            @PathVariable Long id,
            @RequestParam("file") MultipartFile file,
            @RequestParam("newEndDate") @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate newEndDate,
            Authentication authentication) throws IOException {
        AppUser actor = (AppUser) authentication.getPrincipal();
        return ResponseEntity.ok(amendmentService.register(id, file, newEndDate, actor));
    }

    @PutMapping(value = "/{id}/amendments/{attachmentId}/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("@contractAuthorization.isAdminControle(authentication)")
    public ResponseEntity<Void> replaceAmendmentDocument(
            @PathVariable Long id,
            @PathVariable Long attachmentId,
            @RequestParam("file") MultipartFile file,
            Authentication authentication) throws IOException {
        AppUser actor = (AppUser) authentication.getPrincipal();
        amendmentService.replaceDocument(id, attachmentId, file, actor);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/technical-opinion/preview")
    @PreAuthorize("@contractAuthorization.canRead(#id, authentication)")
    public ResponseEntity<TextPayload> previewTechnicalOpinion(
            @PathVariable Long id, @RequestBody TextPayload payload) {
        var resolved = technicalOpinionService.previewOwnOpinion(id, payload.text());
        return ResponseEntity.ok(new TextPayload(resolved));
    }

    @GetMapping("/{id}/technical-opinion/mine")
    @PreAuthorize("@contractAuthorization.isAssignedFiscal(#id, authentication)")
    public ResponseEntity<TextPayload> myTechnicalOpinion(@PathVariable Long id, Principal principal) {
        var text = technicalOpinionService.getMyOpinion(id, principal.getName());
        return ResponseEntity.ok(new TextPayload(text));
    }

    @GetMapping("/{id}/technical-opinion/collective")
    @PreAuthorize("hasAnyRole('ADMIN', 'CONTROLE_INTERNO')")
    public ResponseEntity<TextPayload> collectiveTechnicalOpinion(@PathVariable Long id) {
        var text = technicalOpinionService.previewCollective(id);
        return ResponseEntity.ok(new TextPayload(text));
    }

    @GetMapping("/{id}/technical-opinion/progress")
    @PreAuthorize("@contractAuthorization.canRead(#id, authentication)")
    public ResponseEntity<List<TechnicalOpinionService.FiscalProgress>> technicalOpinionProgress(
            @PathVariable Long id) {
        return ResponseEntity.ok(technicalOpinionService.getProgress(id));
    }

    @PostMapping("/{id}/technical-opinion/submit")
    @PreAuthorize("@contractAuthorization.isAssignedFiscal(#id, authentication)")
    public ResponseEntity<TextPayload> submitTechnicalOpinion(
            @PathVariable Long id, @RequestBody TextPayload payload, Principal principal) {
        var message = technicalOpinionService.submit(id, principal.getName(), payload.text());
        return ResponseEntity.ok(new TextPayload(message));
    }

    @GetMapping("/{id}/supplier-mask/preview")
    @PreAuthorize("@contractAuthorization.canRead(#id, authentication)")
    public ResponseEntity<TextPayload> previewSupplierMask(@PathVariable Long id) {
        var text = supplierMaskService.preview(id);
        return ResponseEntity.ok(new TextPayload(text));
    }
}
