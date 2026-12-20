package br.com.phdigitalcode.azzo.agenda.pro.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.util.Arrays;
import java.util.Optional;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import br.com.phdigitalcode.azzo.agenda.pro.dto.SalonDtos;
import br.com.phdigitalcode.azzo.agenda.pro.entity.Tenant;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantRepository;

/** Rota publica das comodidades do salao, com o salao por parametro (20/12/2026). */
class PublicSalonAmenitiesControllerTest {

  private final UUID tenantId = UUID.randomUUID();
  private TenantRepository tenantRepository;
  private PublicSalonAmenitiesController controller;

  @BeforeEach
  void setUp() {
    tenantRepository = mock(TenantRepository.class);
    controller = new PublicSalonAmenitiesController(tenantRepository);
  }

  @Test
  void caminhoFicaSobPublicSalonsERecebeSoOTenantSemLogin() throws NoSuchMethodException {
    assertThat(PublicSalonAmenitiesController.class.getAnnotation(RequestMapping.class).value())
        .containsExactly("/api/v1/public/salons/amenities");
    Method m = PublicSalonAmenitiesController.class.getMethod("consultar", String.class);
    assertThat(Arrays.stream(m.getParameters()).map(p -> p.getAnnotation(RequestParam.class).value()))
        .containsExactly("tenantId");
    assertThat(m.getAnnotation(PreAuthorize.class)).isNull();
  }

  @Test
  void devolveAsComodidadesDoSalaoDoParametro() {
    Tenant t = new Tenant();
    t.setId(tenantId);
    t.setHasParking(true);
    t.setAcceptsDebitCard(true);
    t.setLateToleranceMinutes(15);
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.of(t));

    ResponseEntity<SalonDtos.Amenities> r = controller.consultar(tenantId.toString());

    assertThat(r.getStatusCode().value()).isEqualTo(200);
    assertThat(r.getBody().hasParking).isTrue();
    assertThat(r.getBody().acceptsDebitCard).isTrue();
    assertThat(r.getBody().lateToleranceMinutes).isEqualTo(15);
    assertThat(r.getBody().acceptsCreditCard).as("nao informado").isNull();
  }

  @Test
  void salaoInexistenteDa404() {
    when(tenantRepository.findById(tenantId)).thenReturn(Optional.empty());

    assertThat(controller.consultar(tenantId.toString()).getStatusCode().value()).isEqualTo(404);
  }

  @Test
  void tenantInvalidoDa400SemConsultarOBanco() {
    assertThatThrownBy(() -> controller.consultar("nao-e-uuid"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("tenantId inválido");
    verify(tenantRepository, never()).findById(any());
  }
}
