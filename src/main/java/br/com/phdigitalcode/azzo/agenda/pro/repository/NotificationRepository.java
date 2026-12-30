package br.com.phdigitalcode.azzo.agenda.pro.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import br.com.phdigitalcode.azzo.agenda.pro.entity.Notification;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.StatusNotification;

/** Espelha {@code modules/notifications/domain/repository/NotificationRepository.java}. */
@Repository
public interface NotificationRepository
    extends JpaRepository<Notification, UUID>, JpaSpecificationExecutor<Notification> {

  /**
   * Apaga o contato e o texto das notificacoes enviadas ao titular anonimizado.
   *
   * Nao ha {@code client_id} aqui: chega-se pelo agendamento. O destino e o telefone ou o e-mail
   * dele, e o texto traz o nome — anonimizar sem passar por aqui deixava o contato guardado.
   * {@code destination} nao aceita nulo, entao recebe o marcador.
   */
  @Modifying
  @Transactional
  @Query(
      value =
          "UPDATE notifications SET destination = '[ANONIMIZADO]', message = NULL, "
              + "error_message = NULL "
              + "WHERE tenant_id = :tenantId AND appointment_id IN "
              + "(SELECT a.id FROM appointments a WHERE a.tenant_id = :tenantId "
              + "AND a.client_id = :clientId)",
      nativeQuery = true)
  int anonimizarPorClienteRaw(@Param("tenantId") UUID tenantId, @Param("clientId") UUID clientId);

  Optional<Notification> findByIdAndTenantId(UUID id, UUID tenantId);

  long deleteByIdAndTenantId(UUID id, UUID tenantId);

  long deleteByTenantId(UUID tenantId);

  Optional<Notification> findFirstByTenantIdAndAppointmentIdAndChannelAndDestination(
      UUID tenantId, UUID appointmentId, String channel, String destination);

  /** O indice unico uq_notifications_appointment_channel_destination, sem janela de tempo. */
  boolean existsByAppointmentIdAndChannelAndDestination(UUID appointmentId, String channel, String destination);

  /** Avisos enviados destes canais sobre atendimentos do cliente que ainda vao acontecer, o mais novo primeiro. */
  @Query(
      "select n from Notification n where n.tenantId = :tenantId and n.channel in :channels "
          + "and n.status = :status and n.sentAt is not null and n.appointmentId in ("
          + "select a.id from Agendamento a where a.tenantId = :tenantId and a.clientId = :clientId "
          + "and a.date >= :hoje and a.status in :situacoes) order by n.sentAt desc")
  List<Notification> enviadasDeAtendimentosFuturos(
      @Param("tenantId") UUID tenantId,
      @Param("clientId") UUID clientId,
      @Param("channels") List<String> channels,
      @Param("status") StatusNotification status,
      @Param("hoje") java.time.LocalDate hoje,
      @Param("situacoes") List<br.com.phdigitalcode.azzo.agenda.pro.entity.enums.StatusAgendamento> situacoes);

  @Query(
      "select (count(n) > 0) from Notification n where n.tenantId = :tenantId "
          + "and n.appointmentId = :appointmentId and n.channel in :channels "
          + "and n.status = :status")
  boolean existsSentByAppointmentAndChannelsRaw(
      @Param("tenantId") UUID tenantId,
      @Param("appointmentId") UUID appointmentId,
      @Param("channels") List<String> channels,
      @Param("status") StatusNotification status);

  default boolean existsSentByAppointmentAndChannels(
      UUID tenantId, UUID appointmentId, List<String> channels) {
    return existsSentByAppointmentAndChannelsRaw(
        tenantId, appointmentId, channels, StatusNotification.SENT);
  }

  @Query(
      "select n from Notification n where n.tenantId = :tenantId and n.channel = :channel "
          + "and n.destination = :destination and n.status = :status "
          + "and n.errorMessage = :errorMessage and n.createdAt >= :threshold")
  List<Notification> findRecentByErrorMessage(
      @Param("tenantId") UUID tenantId,
      @Param("channel") String channel,
      @Param("destination") String destination,
      @Param("status") StatusNotification status,
      @Param("errorMessage") String errorMessage,
      @Param("threshold") Instant threshold);

  @Query(
      "select n from Notification n where n.tenantId = :tenantId and n.channel = :channel "
          + "and n.destination = :destination and n.status = :status "
          + "and n.message = :message and n.createdAt >= :threshold")
  List<Notification> findRecentByMessage(
      @Param("tenantId") UUID tenantId,
      @Param("channel") String channel,
      @Param("destination") String destination,
      @Param("status") StatusNotification status,
      @Param("message") String message,
      @Param("threshold") Instant threshold);

  @Modifying
  @Transactional
  @Query(
      "update Notification n set n.viewedAt = :viewedAt "
          + "where n.tenantId = :tenantId and n.viewedAt is null")
  long markAllViewedByTenant(@Param("tenantId") UUID tenantId, @Param("viewedAt") Instant viewedAt);

  /** O mesmo recorte de {@code NotificationSpecifications.doProfissional}. */
  @Modifying
  @Transactional
  @Query(
      "update Notification n set n.viewedAt = :viewedAt "
          + "where n.tenantId = :tenantId and n.viewedAt is null "
          + "and (n.professionalId = :professionalId or n.appointmentId in "
          + "(select a.id from Agendamento a where a.tenantId = :tenantId and a.professionalId = :professionalId))")
  long markAllViewedByProfessional(
      @Param("tenantId") UUID tenantId,
      @Param("professionalId") UUID professionalId,
      @Param("viewedAt") Instant viewedAt);

  /**
   * Notificacoes para o MESMO numero que nao estao ligadas a agendamento do cliente (erro de
   * entrega, alerta). {@code telefone} e DDD + numero; compara pelo fim, com ou sem 55 e mascara.
   */
  @Modifying
  @Transactional
  @Query(
      value =
          "UPDATE notifications SET destination = '[ANONIMIZADO]', message = NULL, error_message = NULL "
              + "WHERE tenant_id = :tenantId AND destination <> '[ANONIMIZADO]' "
              + "AND length(regexp_replace(destination, '[^0-9]', '', 'g')) >= :tamanho "
              + "AND right(regexp_replace(destination, '[^0-9]', '', 'g'), :tamanho) = :telefone",
      nativeQuery = true)
  int anonimizarPorTelefoneRaw(
      @Param("tenantId") UUID tenantId, @Param("telefone") String telefone, @Param("tamanho") int tamanho);
}
