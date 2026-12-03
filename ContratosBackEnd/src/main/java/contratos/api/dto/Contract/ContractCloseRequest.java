package contratos.api.dto.Contract;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/** Encerramento do contrato: data em que acabou e o motivo (fim sem renovação, rescisão...). */
public record ContractCloseRequest(
        @NotNull(message = "Informe a data do encerramento") LocalDate closedAt,
        @NotBlank(message = "Informe o motivo do encerramento") @Size(max = 500) String reason
) {
}
