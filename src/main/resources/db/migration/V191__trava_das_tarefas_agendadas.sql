-- Trava das tarefas agendadas (ShedLock, provedor JDBC). Uma linha por tarefa; so a copia da API que
-- conseguir atualizar a linha roda a tarefa. Necessaria para duas copias da API conviverem (troca blue-green)
-- sem lembrete, cobranca ou NFS-e em dobro.
--
-- Migration aditiva (tabela nova): nao toca em dado existente e a versao anterior da API ignora a tabela.
-- Colunas e tipos exatamente como o ShedLock exige para PostgreSQL (UTC, sem fuso; `name` e a chave primaria).
CREATE TABLE IF NOT EXISTS shedlock (
    name       VARCHAR(64)  NOT NULL,
    lock_until TIMESTAMP    NOT NULL,
    locked_at  TIMESTAMP    NOT NULL,
    locked_by  VARCHAR(255) NOT NULL,
    PRIMARY KEY (name)
);
