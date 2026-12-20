package br.com.phdigitalcode.azzo.agenda.pro.controller;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import br.com.phdigitalcode.azzo.agenda.pro.dto.StatusDeFuncionamentoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.security.ContextoTenant;
import br.com.phdigitalcode.azzo.agenda.pro.service.ServicoStatusDeFuncionamento;

/**
 * {@code GET /api/v1/salon/open-status?date=AAAA-MM-DD}: se o salao do usuario logado abre na data
 * (horario semanal + Dias de inatividade). Rota da aplicacao, separada da interna do assistente
 * ({@code /api/v1/internal/assistant/tenant/open-status}); as duas usam o mesmo
 * {@link ServicoStatusDeFuncionamento} (20/12/2026).
 *
 * <p>O salao vem do JWT, nunca de parametro: um usuario de um salao nao consulta outro. Papel igual
 * as leituras vizinhas ({@code GET /salon/closures}, {@code GET /settings/business-hours/table}).
 */
@RestController
@RequestMapping("/api/v1/salon/open-status")
public class SalonOpenStatusController {

  private final ServicoStatusDeFuncionamento servicoStatusDeFuncionamento;
  private final ContextoTenant contextoTenant;

  public SalonOpenStatusController(
      ServicoStatusDeFuncionamento servicoStatusDeFuncionamento, ContextoTenant contextoTenant) {
    this.servicoStatusDeFuncionamento = servicoStatusDeFuncionamento;
    this.contextoTenant = contextoTenant;
  }

  @GetMapping
  @PreAuthorize("hasAnyRole('OWNER', 'PROFESSIONAL', 'STAFF')")
  public StatusDeFuncionamentoResponse consultar(@RequestParam("date") String date) {
    UUID tenantId = contextoTenant.obterTenantIdOuFalhar();
    return servicoStatusDeFuncionamento.consultar(tenantId, lerData(date));
  }

  /** Data fora do formato vira 400 com mensagem clara (o DateTimeParseException viraria 500). */
  static LocalDate lerData(String date) {
    try {
      return LocalDate.parse(date == null ? "" : date.trim());
    } catch (DateTimeParseException e) {
      throw new IllegalArgumentException("Data inválida: use o formato AAAA-MM-DD.");
    }
  }
}
