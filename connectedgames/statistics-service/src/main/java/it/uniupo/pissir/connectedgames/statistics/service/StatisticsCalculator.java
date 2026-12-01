package it.uniupo.pissir.connectedgames.statistics.service;

import it.uniupo.pissir.connectedgames.statistics.dto.statistics.LeaderboardEntry;
import it.uniupo.pissir.connectedgames.statistics.model.StatisticType;
import it.uniupo.pissir.connectedgames.statistics.model.Statistica;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Calcolo degli indicatori. Ogni {@link Statistica} è un aggregato mensile: per combinarne più
 * d'uno (più mesi, locali o tipologie) percentuali e medie si pesano sulle partite giocate
 * dell'aggregato a cui appartengono.
 */
public class StatisticsCalculator {

    /** Aggregato di una riga: tutte le dimensioni tranne {@code tipo} e {@code valore}. */
    private record Chiave(Long playerId, Long teamId, Long localeId, Long gameId, Long gameTypeId, String periodo) {
    }

    private record Candidato(long playerId, double score, double matches) {
    }

    /** Percentuale di vittorie (0-100); {@code null} senza partite. */
    public Double calculateWinRate(int wins, int matches) {
        return matches == 0 ? null : wins * 100.0 / matches;
    }

    /** Percentuale di vittorie complessiva delle righe: le vittorie di ogni aggregato sommate. */
    public Double calculateWinRate(List<Statistica> rows) {
        double matches = 0;
        double wins = 0;
        for (Map<StatisticType, Double> values : byKey(rows).values()) {
            double played = values.getOrDefault(StatisticType.PARTITE_GIOCATE, 0.0);
            matches += played;
            wins += played * values.getOrDefault(StatisticType.PERCENTUALE_VITTORIE, 0.0) / 100;
        }
        return matches == 0 ? null : wins * 100 / matches;
    }

    /** Media semplice; {@code null} se non ci sono elementi. */
    public Double calculateAverage(double total, double count) {
        return count == 0 ? null : total / count;
    }

    /** Media dell'indicatore {@code tipo} delle righe, pesata sulle partite giocate di ogni aggregato. */
    public Double calculateAverage(List<Statistica> rows, StatisticType tipo) {
        double total = 0;
        double weights = 0;
        for (Map<StatisticType, Double> values : byKey(rows).values()) {
            Double value = values.get(tipo);
            double played = values.getOrDefault(StatisticType.PARTITE_GIOCATE, 0.0);
            if (value != null && played > 0) {
                total += value * played;
                weights += played;
            }
        }
        return calculateAverage(total, weights);
    }

    /**
     * Graduatoria dei giocatori delle righe secondo l'indice configurato (UC-36). Sono esclusi i
     * giocatori sotto {@code minMatches} partite; a parità di indice si guarda il numero di partite,
     * e chi è pari in entrambi condivide la posizione. Il nome è lasciato al chiamante.
     */
    public List<LeaderboardEntry> calculateLeaderboard(List<Statistica> rows, StatisticType index, int minMatches) {
        Map<Long, List<Statistica>> byPlayer = new HashMap<>();
        for (Statistica row : rows) {
            if (row.getPlayerId() != null) {
                byPlayer.computeIfAbsent(row.getPlayerId(), id -> new ArrayList<>()).add(row);
            }
        }
        List<Candidato> candidates = new ArrayList<>();
        byPlayer.forEach((playerId, playerRows) -> {
            double matches = playerRows.stream().filter(r -> r.getTipo() == StatisticType.PARTITE_GIOCATE)
                    .mapToDouble(Statistica::getValore).sum();
            Double score = switch (index) {
                case PARTITE_GIOCATE -> matches;
                case PERCENTUALE_VITTORIE -> calculateWinRate(playerRows);
                default -> calculateAverage(playerRows, index);
            };
            if (matches >= minMatches && score != null) {
                candidates.add(new Candidato(playerId, score, matches));
            }
        });
        candidates.sort(Comparator.comparingDouble(Candidato::score).reversed()
                .thenComparing(Comparator.comparingDouble(Candidato::matches).reversed())
                .thenComparingLong(Candidato::playerId));

        List<LeaderboardEntry> entries = new ArrayList<>();
        int position = 0;
        for (int i = 0; i < candidates.size(); i++) {
            Candidato candidate = candidates.get(i);
            Candidato previous = i == 0 ? null : candidates.get(i - 1);
            if (previous == null || previous.score() != candidate.score() || previous.matches() != candidate.matches()) {
                position = i + 1;
            }
            entries.add(new LeaderboardEntry(position, candidate.playerId(), null, candidate.score()));
        }
        return entries;
    }

    private static Map<Chiave, Map<StatisticType, Double>> byKey(List<Statistica> rows) {
        Map<Chiave, Map<StatisticType, Double>> keys = new HashMap<>();
        for (Statistica row : rows) {
            Chiave key = new Chiave(row.getPlayerId(), row.getTeamId(), row.getLocaleId(), row.getGameId(),
                    row.getGameTypeId(), row.getPeriodoRiferimento());
            keys.computeIfAbsent(key, k -> new EnumMap<>(StatisticType.class)).put(row.getTipo(), row.getValore());
        }
        return keys;
    }
}
