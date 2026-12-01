package it.uniupo.pissir.connectedgames.infrastructure.db;

import com.zaxxer.hikari.HikariConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * Gestisce le connessioni JDBC del microservizio.
 *
 * <p>Ogni thread usa una sola connessione, presa dal pool alla prima chiamata di
 * {@link #getConnection()} e restituita con {@link #closeConnection()}. Così i DAO invocati
 * dallo stesso service condividono la connessione e quindi la transazione aperta con
 * {@link #beginTransaction()}. Nel server REST la connessione viene chiusa al termine di ogni
 * richiesta.
 */
public class DBManager {

    private static final Logger LOG = LoggerFactory.getLogger(DBManager.class);

    private final HikariDataSource dataSource;
    private final ThreadLocal<Connection> currentConnection = new ThreadLocal<>();

    public DBManager(String jdbcUrl, String username, String password) {
        HikariConfig config = new HikariConfig();
        config.setJdbcUrl(jdbcUrl);
        config.setUsername(username);
        config.setPassword(password);
        config.setMaximumPoolSize(10);
        this.dataSource = new HikariDataSource(config);
    }

    public Connection getConnection() throws SQLException {
        Connection connection = currentConnection.get();
        if (connection == null) {
            connection = dataSource.getConnection();
            currentConnection.set(connection);
        }
        return connection;
    }

    public void closeConnection() {
        Connection connection = currentConnection.get();
        if (connection == null) {
            return;
        }
        currentConnection.remove();
        // Una transazione rimasta aperta (es. per un'eccezione) non deve tornare nel pool.
        rollback(connection);
        try {
            connection.close();
        } catch (SQLException e) {
            LOG.warn("Chiusura della connessione non riuscita", e);
        }
    }

    public void beginTransaction() throws SQLException {
        getConnection().setAutoCommit(false);
    }

    public void commit() throws SQLException {
        Connection connection = getConnection();
        connection.commit();
        connection.setAutoCommit(true);
    }

    public void rollback() {
        Connection connection = currentConnection.get();
        if (connection != null) {
            rollback(connection);
        }
    }

    private static void rollback(Connection connection) {
        try {
            if (!connection.getAutoCommit()) {
                connection.rollback();
                connection.setAutoCommit(true);
            }
        } catch (SQLException e) {
            LOG.warn("Rollback della transazione non riuscito", e);
        }
    }
}
