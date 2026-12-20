package br.com.phdigitalcode.azzo.agenda.pro.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import br.com.phdigitalcode.azzo.agenda.pro.dto.SettingsDtos;
import br.com.phdigitalcode.azzo.agenda.pro.dto.StatusDeFuncionamentoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.entity.TenantSpecialClosureDate;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantSpecialClosureDateRepository;

/** Regra de "o salao abre nesta data?" usada pelo assistente (20/12/2026). */
class ServicoStatusDeFuncionamentoTest {

  private final UUID tenantId = UUID.randomUUID();
  // 25/12/2026 e sexta; 27/12/2026 e domingo.
  private final LocalDate sexta = LocalDate.of(2026, 12, 25);
  private final LocalDate domingo = LocalDate.of(2026, 12, 27);

  private TenantOperationalSettingsService horarios;
  private TenantSpecialClosureDateRepository fechamentos;
  private ServicoStatusDeFuncionamento servico;

  @BeforeEach
  void setUp() {
    horarios = mock(TenantOperationalSettingsService.class);
    fechamentos = mock(TenantSpecialClosureDateRepository.class);
    servico = new ServicoStatusDeFuncionamento(horarios, fechamentos);
    when(horarios.getBusinessHoursFromTable(tenantId))
        .thenReturn(
            List.of(
                dia("FRIDAY", true, "09:00:00", "19:00:00", "12:00:00", "13:00:00"),
                dia("SUNDAY", false, "09:00:00", "19:00:00", null, null)));
  }

  @Test
  void diaUtilSemFechamentoEstaAbertoComHorarioEPausa() {
    StatusDeFuncionamentoResponse r = servico.consultar(tenantId, sexta);

    assertThat(r.open).isTrue();
    assertThat(r.reason).isEqualTo("OPEN");
    assertThat(r.date).isEqualTo("2026-12-25");
    assertThat(r.dayOfWeek).isEqualTo("FRIDAY");
    assertThat(r.openTime).isEqualTo("09:00");
    assertThat(r.closeTime).isEqualTo("19:00");
    assertThat(r.breakStart).isEqualTo("12:00");
    assertThat(r.breakEnd).isEqualTo("13:00");
    assertThat(r.partialClosures).isEmpty();
  }

  @Test
  void diaDesligadoNoHorarioSemanalEstaFechado() {
    StatusDeFuncionamentoResponse r = servico.consultar(tenantId, domingo);

    assertThat(r.open).isFalse();
    assertThat(r.reason).isEqualTo("WEEKLY_DAY_OFF");
    assertThat(r.openTime).isNull();
  }

  @Test
  void diaAusenteDoHorarioSemanalEstaFechado() {
    StatusDeFuncionamentoResponse r = servico.consultar(tenantId, LocalDate.of(2026, 12, 21)); // segunda

    assertThat(r.open).isFalse();
    assertThat(r.reason).isEqualTo("WEEKLY_DAY_OFF");
  }

  @Test
  void feriadoDoDiaInteiroVenceOHorarioSemanal() {
    TenantSpecialClosureDate natal = new TenantSpecialClosureDate();
    natal.setAllDay(true);
    natal.setClosureType("HOLIDAY");
    natal.setReason("Natal");
    when(fechamentos.findByTenantIdAndClosureDateAndAllDayTrueAndProfessionalIdIsNull(tenantId, sexta))
        .thenReturn(List.of(natal));

    StatusDeFuncionamentoResponse r = servico.consultar(tenantId, sexta);

    assertThat(r.open).isFalse();
    assertThat(r.reason).isEqualTo("SPECIAL_CLOSURE");
    assertThat(r.closureType).isEqualTo("HOLIDAY");
    assertThat(r.openTime).isNull();
  }

  @Test
  void fechamentoDeParteDoDiaMantemAbertoEListaSoOsTrechosDoSalao() {
    TenantSpecialClosureDate tarde = parcial(LocalTime.of(14, 0), LocalTime.of(16, 0), null);
    TenantSpecialClosureDate manha = parcial(LocalTime.of(9, 0), LocalTime.of(10, 30), null);
    TenantSpecialClosureDate doProfissional = parcial(LocalTime.of(11, 0), LocalTime.of(12, 0), UUID.randomUUID());
    when(fechamentos.findByTenantIdAndClosureDateAndAllDayFalse(tenantId, sexta))
        .thenReturn(List.of(tarde, doProfissional, manha));

    StatusDeFuncionamentoResponse r = servico.consultar(tenantId, sexta);

    assertThat(r.open).isTrue();
    assertThat(r.partialClosures)
        .extracting(t -> t.start + "-" + t.end)
        .containsExactly("09:00-10:30", "14:00-16:00");
  }

  private static SettingsDtos.BusinessHoursItemResponse dia(
      String nome, boolean ativo, String abre, String fecha, String pausaInicio, String pausaFim) {
    SettingsDtos.BusinessHoursItemResponse d = new SettingsDtos.BusinessHoursItemResponse();
    d.dayOfWeek = nome;
    d.enabled = ativo;
    d.openTime = abre;
    d.closeTime = fecha;
    d.breakStart = pausaInicio;
    d.breakEnd = pausaFim;
    return d;
  }

  private static TenantSpecialClosureDate parcial(LocalTime inicio, LocalTime fim, UUID profissional) {
    TenantSpecialClosureDate f = new TenantSpecialClosureDate();
    f.setAllDay(false);
    f.setStartTime(inicio);
    f.setEndTime(fim);
    f.setProfessionalId(profissional);
    return f;
  }
}
