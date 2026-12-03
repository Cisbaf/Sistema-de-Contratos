package contratos.service;

import contratos.api.dto.Contract.ContractCloseRequest;
import contratos.api.dto.Contract.ContractResponse;
import contratos.domain.AppUser;
import contratos.domain.Contract;
import contratos.domain.enums.AuditAction;
import contratos.domain.enums.AuditEntityType;
import contratos.domain.enums.ContractStatus;
import contratos.exception.ConflictException;
import contratos.repository.ContractRepository;
import contratos.repository.InterestEmailConfirmationRepository;
import contratos.repository.TechnicalOpinionRepository;
import jakarta.persistence.EntityNotFoundException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;

/**
 * ENC-10 — encerrar e reabrir contrato (pedido de 02/12/2026: contrato que acabou aparecia como "Vencido").
 * Encerrado sai do ciclo: não edita, não renova, não recebe alertas; continua aceitando lançamentos (notas atrasadas),
 * ateste e anexos. Admin e Controle Interno encerram (com data e motivo); só o Admin reabre.
 */
@Service
@RequiredArgsConstructor
public class ContractClosureService {
    private static final DateTimeFormatter BR_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final ZoneId SAO_PAULO = ZoneId.of("America/Sao_Paulo");

    private final ContractRepository contracts;
    private final InterestEmailConfirmationRepository interestRepository;
    private final TechnicalOpinionRepository technicalOpinionRepository;
    private final ContractStatusService contractStatusService;
    private final AuditService auditService;

    @Transactional
    public ContractResponse close(Long contractId, ContractCloseRequest request, AppUser actor) {
        Contract contract = lock(contractId);
        if (contract.isEncerrado()) {
            throw new ConflictException("Este contrato já está encerrado.");
        }

        LocalDate closedAt = request.closedAt();
        LocalDate hoje = LocalDate.now(SAO_PAULO);
        if (closedAt.isAfter(hoje)) {
            throw new IllegalArgumentException("A data do encerramento não pode ser depois de hoje (" + hoje.format(BR_DATE) + ")");
        }
        if (closedAt.isBefore(contract.getStartDate())) {
            throw new IllegalArgumentException("A data do encerramento não pode ser antes do início da vigência ("
                    + contract.getStartDate().format(BR_DATE) + ")");
        }
        String reason = request.reason().trim();

        ContractStatus previousStatus = contract.getStatus();
        contractStatusService.close(contract, actor, closedAt, reason);

        // Sem ciclo de renovação daqui em diante: confirmações e pareceres em andamento não valem mais.
        // Documentos gerados e anexos ficam.
        interestRepository.deleteByContract_Id(contractId);
        technicalOpinionRepository.deleteByContract_Id(contractId);

        String details = new AuditChangeLog()
                .field("Status", previousStatus, contract.getStatus())
                .note("Encerrado em " + closedAt.format(BR_DATE) + ". Motivo: " + reason)
                .build();
        auditService.record(actor, AuditAction.UPDATE, AuditEntityType.CONTRACT, contract.getId(), contract.getId(),
                "Contrato " + contract.getNumberContract() + " encerrado", details);

        return EntityMapper.contract(contract, List.of());
    }

    @Transactional
    public ContractResponse reopen(Long contractId, AppUser actor) {
        Contract contract = lock(contractId);
        if (!contract.isEncerrado()) {
            throw new ConflictException("Só um contrato encerrado pode ser reaberto.");
        }
        LocalDate closedAt = contract.getClosedAt();
        String reason = contract.getClosingReason();

        contractStatusService.reopen(contract, actor);
        // Volta como "Em vigência" e segue o prazo de hoje (pode cair direto em "Aguardando e-mail").
        contractStatusService.updateByDeadline(contract, LocalDate.now(SAO_PAULO));

        String details = new AuditChangeLog()
                .field("Status", ContractStatus.ENCERRADO, contract.getStatus())
                .note("Reaberto. Estava encerrado em " + (closedAt == null ? "—" : closedAt.format(BR_DATE))
                        + ". Motivo anterior: " + (reason == null ? "—" : reason))
                .build();
        auditService.record(actor, AuditAction.UPDATE, AuditEntityType.CONTRACT, contract.getId(), contract.getId(),
                "Contrato " + contract.getNumberContract() + " reaberto", details);

        return EntityMapper.contract(contract, List.of());
    }

    /** Trava a linha: encerrar e reabrir (ou registrar aditivo) ao mesmo tempo não passam juntos pela checagem. */
    private Contract lock(Long contractId) {
        return contracts.findByIdForUpdate(contractId)
                .orElseThrow(() -> new EntityNotFoundException("Contrato não encontrado"));
    }
}
