package br.com.phdigitalcode.azzo.agenda.pro.controller;

import java.time.LocalDate;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import br.com.phdigitalcode.azzo.agenda.pro.dto.StatusDeFuncionamentoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantRepository;
import br.com.phdigitalcode.azzo.agenda.pro.service.ServicoStatusDeFuncionamento;

/**
 * {@code GET /api/v1/public/salons/open-status?tenantId=UUID&date=AAAA-MM-DD}: se o salao abre na
 * data, sem login, com o salao por parametro (pedido do dono, 20/12/2026). Publica como as demais
 * {@code /api/v1/public/**} (SecurityConfig). Devolve so aberto/fechado, horarios e trechos
 * fechados; o motivo livre do fechamento nunca sai (mesmo DTO da rota com login e da interna).
 *
 * <p>Caminho literal: o Spring prefere {@code /salons/open-status} a {@code /salons/{slug}} de
 * {@link PublicSalonsController}. tenantId ou data invalidos dao 400; salao inexistente, 404.
 */
@RestController
@RequestMapping("/api/v1/public/salons/open-status")
public class PublicSalonOpenStatusController {

  private final ServicoStatusDeFuncionamento servicoStatusDeFuncionamento;
  private final TenantRepository tenantRepository;

  public PublicSalonOpenStatusController(
      ServicoStatusDeFuncionamento servicoStatusDeFuncionamento, TenantRepository tenantRepository) {
    this.servicoStatusDeFuncionamento = servicoStatusDeFuncionamento;
    this.tenantRepository = tenantRepository;
  }

  @GetMapping
  public ResponseEntity<StatusDeFuncionamentoResponse> consultar(
      @RequestParam("tenantId") String tenantId, @RequestParam("date") String date) {
    UUID tid = lerTenant(tenantId);
    LocalDate data = SalonOpenStatusController.lerData(date);
    if (!tenantRepository.existsById(tid)) {
      return ResponseEntity.status(HttpStatus.NOT_FOUND).build();
    }
    return ResponseEntity.ok(servicoStatusDeFuncionamento.consultar(tid, data));
  }

  static UUID lerTenant(String tenantId) {
    try {
      return UUID.fromString(tenantId == null ? "" : tenantId.trim());
    } catch (IllegalArgumentException e) {
      throw new IllegalArgumentException("tenantId inválido: use o UUID do salão.");
    }
  }
}
