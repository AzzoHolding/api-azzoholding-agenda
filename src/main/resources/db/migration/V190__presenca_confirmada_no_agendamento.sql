-- "Compareceu" na faixa "Presenca a confirmar" da agenda nao mudava nada quando o agendamento ja estava CONFIRMED:
-- o atendimento voltava para a lista e ficava la para sempre. Agora a presenca fica gravada (coluna aditiva, anulavel).
-- Concluir o atendimento segue sendo da comanda, que e quem gera comissao e pontos.
ALTER TABLE appointments ADD COLUMN IF NOT EXISTS presenca_confirmada_em timestamptz;
