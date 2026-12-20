package br.com.phdigitalcode.azzo.agenda.pro.dto;

import java.util.ArrayList;
import java.util.List;

/**
 * Se o salao abre numa data. Resposta de {@code GET /api/v1/salon/open-status} (aplicacao, salao do
 * JWT) e de {@code GET /api/v1/internal/assistant/tenant/open-status} (assistente, com chave interna).
 *
 * <p>{@code reason}: {@code OPEN} (abre), {@code WEEKLY_DAY_OFF} (o dia da semana esta desligado em
 * Configuracoes &gt; Horarios) ou {@code SPECIAL_CLOSURE} (fechamento do dia inteiro cadastrado em
 * Dias de inatividade; {@code closureType} diz o tipo: HOLIDAY, VACATION, RECESS, INTERNAL_EVENT,
 * MANUAL). O texto livre do motivo do fechamento nao vai na resposta, pela mesma cautela da
 * auditoria (pode citar pessoas).
 *
 * <p>Fechamento de so parte do dia nao fecha o salao: ele continua {@code open = true} e o trecho
 * vem em {@code partialClosures}. Horas em {@code HH:mm}, no horario local do salao.
 */
public class StatusDeFuncionamentoResponse {

  public String date;
  /** MONDAY..SUNDAY. */
  public String dayOfWeek;
  public boolean open;
  public String reason;
  public String closureType;
  public String openTime;
  public String closeTime;
  public String breakStart;
  public String breakEnd;
  public List<Trecho> partialClosures = new ArrayList<>();

  public static class Trecho {
    public String start;
    public String end;

    public Trecho() {}

    public Trecho(String start, String end) {
      this.start = start;
      this.end = end;
    }
  }
}
