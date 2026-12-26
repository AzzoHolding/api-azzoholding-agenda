package br.com.phdigitalcode.azzo.agenda.pro.controller;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import br.com.phdigitalcode.azzo.agenda.pro.dto.AgentePorSalaoDtos;
import br.com.phdigitalcode.azzo.agenda.pro.service.ServicoAgentePorSalao;
import jakarta.validation.Valid;

/** Usado pela gestao (tela Operacao), pelo proxy administrativo: fica sob {@code admin/system/} por isso. */
@RestController
@RequestMapping("/api/v1/admin/system/agente")
@PreAuthorize("hasRole('ADMIN')")
public class AgentePorSalaoController {

  private final ServicoAgentePorSalao servico;

  public AgentePorSalaoController(ServicoAgentePorSalao servico) {
    this.servico = servico;
  }

  @GetMapping
  public AgentePorSalaoDtos.Lista listar() {
    return servico.listar();
  }

  @PatchMapping("/{tenantId}")
  public AgentePorSalaoDtos.Item alterar(
      @PathVariable("tenantId") UUID tenantId, @Valid @RequestBody AgentePorSalaoDtos.Alteracao pedido) {
    return servico.alterar(tenantId, pedido.ativo());
  }
}
