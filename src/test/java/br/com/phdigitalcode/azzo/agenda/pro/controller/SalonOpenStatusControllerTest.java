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
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;

import br.com.phdigitalcode.azzo.agenda.pro.dto.StatusDeFuncionamentoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.security.ContextoTenant;
import br.com.phdigitalcode.azzo.agenda.pro.service.ServicoStatusDeFuncionamento;

/** Rota da aplicacao para "o salao abre nesta data?", com o salao do JWT (20/12/2026). */
class SalonOpenStatusControllerTest {

  private final UUID tenantDoLogin = UUID.randomUUID();

  private ServicoStatusDeFuncionamento servico;
  private ContextoTenant contextoTenant;
  private SalonOpenStatusController controller;

  @BeforeEach
  void setUp() {
    servico = mock(ServicoStatusDeFuncionamento.class);
    contextoTenant = mock(ContextoTenant.class);
    when(contextoTenant.obterTenantIdOuFalhar()).thenReturn(tenantDoLogin);
    controller = new SalonOpenStatusController(servico, contextoTenant);
  }

  @Test
  void caminhoNaoTemNadaDoAssistente() {
    assertThat(SalonOpenStatusController.class.getAnnotation(RequestMapping.class).value())
        .containsExactly("/api/v1/salon/open-status");
  }

  @Test
  void soRecebeADataENaoAceitaTenantPorParametro() throws NoSuchMethodException {
    Method m = SalonOpenStatusController.class.getMethod("consultar", String.class);
    assertThat(m.getAnnotation(GetMapping.class)).isNotNull();
    assertThat(Arrays.stream(m.getParameters()).map(p -> p.getAnnotation(RequestParam.class).value()))
        .containsExactly("date");
  }

  @Test
  void exigeLoginDeOwnerProfissionalOuStaff() throws NoSuchMethodException {
    assertThat(SalonOpenStatusController.class.getMethod("consultar", String.class)
            .getAnnotation(PreAuthorize.class).value())
        .isEqualTo("hasAnyRole('OWNER', 'PROFESSIONAL', 'STAFF')");
  }

  @Test
  void consultaOSalaoDoLogin() {
    StatusDeFuncionamentoResponse esperado = new StatusDeFuncionamentoResponse();
    when(servico.consultar(tenantDoLogin, LocalDate.of(2026, 12, 25))).thenReturn(esperado);

    assertThat(controller.consultar("2026-12-25")).isSameAs(esperado);
  }

  @Test
  void dataForaDoFormatoEhErroDoClienteENao500() {
    assertThatThrownBy(() -> controller.consultar("25/12/2026"))
        .isInstanceOf(IllegalArgumentException.class)
        .hasMessageContaining("AAAA-MM-DD");
    verify(servico, never()).consultar(any(), any());
  }
}
