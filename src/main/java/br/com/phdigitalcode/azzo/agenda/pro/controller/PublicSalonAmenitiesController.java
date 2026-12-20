package br.com.phdigitalcode.azzo.agenda.pro.controller;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import br.com.phdigitalcode.azzo.agenda.pro.dto.SalonDtos;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantRepository;
import br.com.phdigitalcode.azzo.agenda.pro.service.ServicoSalonProfile;

/**
 * {@code GET /api/v1/public/salons/amenities?tenantId=UUID}: comodidades do salao (estacionamento,
 * cartao de credito/debito, tolerancia de atraso, criancas, rampa), sem login, com o salao por
 * parametro, para um GPT externo responder a cliente (pedido do dono, 20/12/2026). Mesmo modelo de
 * acesso de {@link PublicSalonOpenStatusController}. Campo null = o salao nao informou.
 *
 * <p>Devolve so as comodidades: nada de contato, documento ou endereco. tenantId invalido da 400;
 * salao inexistente, 404.
 */
@RestController
@RequestMapping("/api/v1/public/salons/amenities")
public class PublicSalonAmenitiesController {

  private final TenantRepository tenantRepository;

  public PublicSalonAmenitiesController(TenantRepository tenantRepository) {
    this.tenantRepository = tenantRepository;
  }

  @GetMapping
  @Transactional(readOnly = true)
  public ResponseEntity<SalonDtos.Amenities> consultar(@RequestParam("tenantId") String tenantId) {
    UUID tid = PublicSalonOpenStatusController.lerTenant(tenantId);
    return tenantRepository
        .findById(tid)
        .map(t -> ResponseEntity.ok(ServicoSalonProfile.comodidadesDe(t)))
        .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).build());
  }
}
