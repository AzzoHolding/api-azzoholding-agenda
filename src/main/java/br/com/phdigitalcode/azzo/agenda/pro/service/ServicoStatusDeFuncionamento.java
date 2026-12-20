package br.com.phdigitalcode.azzo.agenda.pro.service;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import br.com.phdigitalcode.azzo.agenda.pro.dto.SettingsDtos;
import br.com.phdigitalcode.azzo.agenda.pro.dto.StatusDeFuncionamentoResponse;
import br.com.phdigitalcode.azzo.agenda.pro.entity.TenantSpecialClosureDate;
import br.com.phdigitalcode.azzo.agenda.pro.repository.TenantSpecialClosureDateRepository;

/**
 * Diz se o salao abre numa data, juntando as duas fontes que a agenda ja usa: o horario semanal
 * ({@code tenant_business_hours}) e os Dias de inatividade ({@code tenant_special_closure_dates},
 * so os do salao inteiro, sem profissional). Usado pelo assistente para responder "voces abrem
 * dia X?" (rota interna {@code /tenant/open-status}).
 *
 * <p>Ordem: fechamento especial do dia inteiro vence o horario semanal (feriado numa segunda em que
 * o salao abre = fechado). Fechamento de parte do dia nao fecha o dia; vai em {@code partialClosures}.
 */
@Service
public class ServicoStatusDeFuncionamento {

  public static final String OPEN = "OPEN";
  public static final String WEEKLY_DAY_OFF = "WEEKLY_DAY_OFF";
  public static final String SPECIAL_CLOSURE = "SPECIAL_CLOSURE";

  private final TenantOperationalSettingsService tenantOperationalSettingsService;
  private final TenantSpecialClosureDateRepository closureRepository;

  public ServicoStatusDeFuncionamento(
      TenantOperationalSettingsService tenantOperationalSettingsService,
      TenantSpecialClosureDateRepository closureRepository) {
    this.tenantOperationalSettingsService = tenantOperationalSettingsService;
    this.closureRepository = closureRepository;
  }

  /**
   * Somente leitura de proposito: salao sem horarios gravados recebe o padrao sem INSERT (ver
   * {@code getBusinessHoursFromTable}).
   */
  @Transactional(readOnly = true)
  public StatusDeFuncionamentoResponse consultar(UUID tenantId, LocalDate data) {
    StatusDeFuncionamentoResponse r = new StatusDeFuncionamentoResponse();
    r.date = data.toString();
    r.dayOfWeek = data.getDayOfWeek().name();

    Optional<TenantSpecialClosureDate> fechamentoDoDia =
        closureRepository
            .findByTenantIdAndClosureDateAndAllDayTrueAndProfessionalIdIsNull(tenantId, data)
            .stream()
            .findFirst();
    if (fechamentoDoDia.isPresent()) {
      r.open = false;
      r.reason = SPECIAL_CLOSURE;
      r.closureType = fechamentoDoDia.get().getClosureType();
      return r;
    }

    Optional<SettingsDtos.BusinessHoursItemResponse> horario =
        tenantOperationalSettingsService.getBusinessHoursFromTable(tenantId).stream()
            .filter(h -> h.dayOfWeek != null && h.dayOfWeek.trim().equalsIgnoreCase(r.dayOfWeek))
            .findFirst();
    if (horario.isEmpty() || !horario.get().enabled) {
      r.open = false;
      r.reason = WEEKLY_DAY_OFF;
      return r;
    }

    SettingsDtos.BusinessHoursItemResponse h = horario.get();
    r.open = true;
    r.reason = OPEN;
    r.openTime = hhmm(h.openTime);
    r.closeTime = hhmm(h.closeTime);
    r.breakStart = hhmm(h.breakStart);
    r.breakEnd = hhmm(h.breakEnd);
    r.partialClosures =
        closureRepository.findByTenantIdAndClosureDateAndAllDayFalse(tenantId, data).stream()
            .filter(f -> f.getProfessionalId() == null)
            .filter(f -> f.getStartTime() != null && f.getEndTime() != null)
            .sorted(Comparator.comparing(TenantSpecialClosureDate::getStartTime))
            .map(f -> new StatusDeFuncionamentoResponse.Trecho(hhmm(f.getStartTime()), hhmm(f.getEndTime())))
            .collect(Collectors.toCollection(ArrayList::new));
    return r;
  }

  private static String hhmm(LocalTime hora) {
    return hora == null ? null : String.format(Locale.ROOT, "%02d:%02d", hora.getHour(), hora.getMinute());
  }

  private static String hhmm(String hora) {
    if (hora == null || hora.isBlank()) return null;
    return hora.length() >= 5 ? hora.substring(0, 5) : hora;
  }
}
