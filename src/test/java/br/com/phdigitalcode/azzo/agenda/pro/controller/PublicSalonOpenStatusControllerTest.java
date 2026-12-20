package br.com.phdigitalcode.azzo.agenda.pro.controller;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.lang.reflect.Method;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import br.com.phdigitalcode.azzo.agenda.pro.dto.StatusDeFuncionamentoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantRepository;
import br.com.phdigitalcode.azzo.agenda.pro.service.ServicoStatusDeFuncionamento;

/** Rota publica "o salao abre nesta data?", com o salao por parametro (20/12/2026). */
class PublicSalonOpenStatusControllerTest {

  private final UUID tenant = UUID.randomUUID();

  private ServicoStatusDeFuncionamento servico;
  private TenantRepository tenantRepository;
  private PublicSalonOpenStatusController controller;

  @BeforeEach
  void setUp() {
    servico = mock(ServicoStatusDeFuncionamento.class);
    tenantRepository = mock(TenantRepository.class);
    controller = new PublicSalonOpenStatusController(servico, tenantRepository);
  }

  @Test
  void caminhoFicaSobPublicSalons() {
    assertThat(PublicSalonOpenStatusController.class.getAnnotation(RequestMapping.class).value())
        .containsExactly("/api/v1/public/salons/open-status");
  }

  @Test
  void recebeTenantEDataPorParametroSemExigirLogin() throws NoSuchMethodException {
    Method m = PublicSalonOpenStatusController.class.getMethod("consultar", String.class, String.class);
    assertThat(Arrays.stream(m.getParameters()).map(p -> p.getAnnotation(RequestParam.class).value()))
        .containsExactly("tenantId", "date");
    assertThat(m.getAnnotation(PreAuthorize.class)).isNull();
  }

  @Test
  void consultaOSalaoDoParametro() {
    StatusDeFuncionamentoResponse resposta = new StatusDeFuncionamentoResponse();
    when(tenantRepository.existsById(tenant)).thenReturn(true);
    when(servico.consultar(tenant, LocalDate.of(2026, 12, 25))).thenReturn(resposta);

    ResponseEntity<StatusDeFuncionamentoResponse> r = controller.consultar(tenant.toString(), "2026-12-25");

    assertThat(r.getStatusCode().value()).isEqualTo(200);
    assertThat(r.getBody()).isSameAs(resposta);
  }

  @Test
  void salaoInexistenteDa404SemConsultar() {
    when(tenantRepository.existsById(tenant)).thenReturn(false);

    assertThat(controller.consultar(tenant.toString(), "2026-12-25").getStatusCode().value()).isEqualTo(404);
    verify(servico, never()).consultar(any(), any());
  }

  @Test
  void tenantInvalidoDa400() {
    assertThatThrownBy(() -> controller.consultar("nao-e-uuid", "2026-12-25"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("tenantId inválido");
    verify(tenantRepository, never()).existsById(any());
  }

  @Test
  void dataInvalidaDa400() {
    assertThatThrownBy(() -> controller.consultar(tenant.toString(), "25/12/2026"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("Data inválida");
    verify(servico, never()).consultar(any(), any());
  }
}
