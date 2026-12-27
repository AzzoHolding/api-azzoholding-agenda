package br.com.phdigitalcode.azzo.agenda.pro.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import br.com.phdigitalcode.azzo.agenda.pro.entity.ChatMessageEntity;
import br.com.phdigitalcode.azzo.agenda.pro.entity.enums.ChatMessageDirection;

/** Espelha {@code modules/chat/domain/repository/ChatMessageRepository.java}. */
@Repository
public interface ChatMessageRepository extends JpaRepository<ChatMessageEntity, UUID> {

  /**
   * Quando o cliente escreveu pela ultima vez neste salao pelo canal dado (achado INT-002). E o que
   * abre a janela de atendimento de 24 h do WhatsApp: so dentro dela texto livre chega; fora, a Meta
   * aceita, devolve um wamid e descarta.
   */
  @Query(
      value =
          "SELECT MAX(m.created_at) FROM chat_messages m "
              + "JOIN chat_conversations c ON c.id = m.conversation_id "
              + "WHERE m.tenant_id = :tenantId AND m.client_id = :clientId "
              + "AND m.direction = 'INBOUND' AND c.channel = 'WHATSAPP'",
      nativeQuery = true)
  Object ultimaMensagemRecebidaNoWhatsAppRaw(
      @Param("tenantId") UUID tenantId, @Param("clientId") UUID clientId);

  /**
   * Quando o cliente escreveu pela ultima vez neste salao pelo WhatsApp, ou vazio se nunca (achado
   * INT-002). Abre a janela de atendimento de 24 h: so dentro dela texto livre chega; fora, a Meta
   * aceita, devolve um wamid e descarta.
   *
   * <p>Consulta nativa de proposito: JPQL e validada na subida da aplicacao, e um erro nela
   * derrubaria o servico inteiro; nativa so falha ao executar. {@code MAX(timestamptz)} volta como
   * tipos diferentes conforme o driver/Hibernate, entao o resultado e convertido aqui.
   */
  default java.util.Optional<java.time.Instant> ultimaMensagemRecebidaNoWhatsApp(UUID tenantId, UUID clientId) {
    Object bruto = ultimaMensagemRecebidaNoWhatsAppRaw(tenantId, clientId);
    if (bruto == null) return java.util.Optional.empty();
    if (bruto instanceof java.time.Instant instante) return java.util.Optional.of(instante);
    if (bruto instanceof java.time.OffsetDateTime offset) return java.util.Optional.of(offset.toInstant());
    if (bruto instanceof java.time.ZonedDateTime zoned) return java.util.Optional.of(zoned.toInstant());
    if (bruto instanceof java.sql.Timestamp timestamp) return java.util.Optional.of(timestamp.toInstant());
    if (bruto instanceof java.util.Date data) return java.util.Optional.of(data.toInstant());
    throw new IllegalStateException(
        "Tipo inesperado para MAX(created_at): " + bruto.getClass().getName());
  }

  @Query(
      "from ChatMessageEntity m where m.tenantId = :tenantId and m.conversationId = :conversationId "
          + "order by m.createdAt asc, m.id asc")
  List<ChatMessageEntity> listByConversationOrdered(
      @Param("tenantId") UUID tenantId,
      @Param("conversationId") UUID conversationId,
      Pageable pageable);

  @Query(
      "from ChatMessageEntity m where m.tenantId = :tenantId and m.conversationId = :conversationId "
          + "and (m.createdAt > :cursorCreatedAt or (m.createdAt = :cursorCreatedAt and m.id > :cursorId)) "
          + "order by m.createdAt asc, m.id asc")
  List<ChatMessageEntity> listByConversationAfterCursorRaw(
      @Param("tenantId") UUID tenantId,
      @Param("conversationId") UUID conversationId,
      @Param("cursorCreatedAt") Instant cursorCreatedAt,
      @Param("cursorId") UUID cursorId,
      Pageable pageable);

  /** O salao (assistente, agente ou pessoa) ja escreveu para o cliente depois deste instante? */
  boolean existsByTenantIdAndClientIdAndDirectionAndCreatedAtAfter(
      UUID tenantId, UUID clientId, ChatMessageDirection direction, Instant instante);

  /** Linhas {@code [canal, recebidas, enviadas, com falha]} do salao no periodo. */
  @Query(
      value =
          "SELECT c.channel, COUNT(*) FILTER (WHERE m.direction = 'INBOUND'), "
              + "COUNT(*) FILTER (WHERE m.direction = 'OUTBOUND' AND m.status <> 'FAILED'), "
              + "COUNT(*) FILTER (WHERE m.direction = 'OUTBOUND' AND m.status = 'FAILED') "
              + "FROM chat_messages m JOIN chat_conversations c ON c.id = m.conversation_id "
              + "WHERE m.tenant_id = :tenantId AND m.created_at >= :inicio AND m.created_at < :fim "
              + "GROUP BY c.channel ORDER BY COUNT(*) DESC",
      nativeQuery = true)
  List<Object[]> movimentoPorCanal(
      @Param("tenantId") UUID tenantId, @Param("inicio") Instant inicio, @Param("fim") Instant fim);

  long countByTenantIdAndConversationId(UUID tenantId, UUID conversationId);

  Optional<ChatMessageEntity> findByTenantIdAndProviderMessageId(
      UUID tenantId, String providerMessageId);

  /** Espelha {@code chatMessageRepository.delete("tenantId = ?1 and conversationId = ?2", ...)} do original. */
  @Modifying
  @Transactional
  void deleteByTenantIdAndConversationId(UUID tenantId, UUID conversationId);

  /**
   * Apaga so o texto do que ja foi lido e e mais antigo que {@code threshold} (decisao do dono,
   * 02/11/2026). Antes valia o {@code expires_at}, de 2 a 5 dias, lido ou nao: em producao nenhuma
   * mensagem guardava mais o texto. Mensagem enviada pelo salao conta como lida: foi o salao que
   * escreveu. A que chegou do cliente so conta depois de aberta ({@code read_at}).
   */
  @Modifying
  @Transactional
  @Query(
      value =
          "UPDATE chat_messages SET content = NULL, updated_at = NOW() "
              + "WHERE created_at < :threshold AND content IS NOT NULL "
              + "AND (direction = 'OUTBOUND' OR read_at IS NOT NULL)",
      nativeQuery = true)
  int clearExpiredContentsRaw(@Param("threshold") Instant threshold);

  /**
   * Apaga o texto das mensagens do titular anonimizado.
   *
   * A conversa e onde o cliente escreve nome, endereco e telefone por extenso — apagar so a ficha
   * dele deixava tudo isso guardado aqui. As linhas ficam (data, direcao, situacao) porque sao o
   * registro de que houve atendimento; o conteudo, nao.
   */
  @Modifying
  @Transactional
  @Query(
      value =
          "UPDATE chat_messages SET content = NULL, updated_at = NOW() "
              + "WHERE tenant_id = :tenantId AND client_id = :clientId AND content IS NOT NULL",
      nativeQuery = true)
  int anonimizarPorClienteRaw(@Param("tenantId") UUID tenantId, @Param("clientId") UUID clientId);

  @Modifying
  @Transactional
  @Query(
      value =
          "UPDATE chat_messages SET status = 'READ', read_at = :readAt, updated_at = NOW() "
              + "WHERE tenant_id = :tenantId AND conversation_id = :conversationId "
              + "AND direction = 'INBOUND' AND read_at IS NULL",
      nativeQuery = true)
  int markInboundMessagesReadRaw(
      @Param("tenantId") UUID tenantId,
      @Param("conversationId") UUID conversationId,
      @Param("readAt") Instant readAt);

  @Modifying
  @Transactional
  @Query(
      value =
          "UPDATE chat_messages SET expires_at = :expiresAt, updated_at = NOW() "
              + "WHERE tenant_id = :tenantId AND conversation_id = :conversationId "
              + "AND content IS NOT NULL",
      nativeQuery = true)
  int updateExpiresAtByConversationRaw(
      @Param("tenantId") UUID tenantId,
      @Param("conversationId") UUID conversationId,
      @Param("expiresAt") Instant expiresAt);

  default List<ChatMessageEntity> listByConversation(
      UUID tenantId, UUID conversationId, int page, int pageSize) {
    return listByConversationOrdered(
        tenantId, conversationId, PageRequest.of(Math.max(page, 0), Math.max(pageSize, 1)));
  }

  default List<ChatMessageEntity> listByConversationAfterCursor(
      UUID tenantId, UUID conversationId, UUID cursorId, int limit) {
    Pageable pageable = PageRequest.of(0, Math.max(limit, 1));
    if (cursorId == null) {
      return listByConversationOrdered(tenantId, conversationId, pageable);
    }
    // Pentest 14/10/2026 (INT-033): o cursor era buscado so pelo id, sem tenant — a data de uma
    // mensagem de outro salao virava limite da consulta (oraculo de existencia e ordem).
    Optional<ChatMessageEntity> cursor = findById(cursorId)
        .filter(m -> tenantId.equals(m.getTenantId()) && conversationId.equals(m.getConversationId()));
    if (cursor.isEmpty()) {
      return listByConversationOrdered(tenantId, conversationId, pageable);
    }
    return listByConversationAfterCursorRaw(
        tenantId, conversationId, cursor.get().getCreatedAt(), cursorId, pageable);
  }

  default long countByConversation(UUID tenantId, UUID conversationId) {
    return countByTenantIdAndConversationId(tenantId, conversationId);
  }

  default long clearExpiredContents(Instant threshold) {
    if (threshold == null) return 0;
    return clearExpiredContentsRaw(threshold);
  }

  default long markInboundMessagesRead(UUID tenantId, UUID conversationId, Instant readAt) {
    if (tenantId == null || conversationId == null || readAt == null) return 0;
    return markInboundMessagesReadRaw(tenantId, conversationId, readAt);
  }

  default long updateExpiresAtByConversation(UUID tenantId, UUID conversationId, Instant expiresAt) {
    if (tenantId == null || conversationId == null || expiresAt == null) return 0;
    return updateExpiresAtByConversationRaw(tenantId, conversationId, expiresAt);
  }
}
