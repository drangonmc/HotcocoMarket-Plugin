package cn.hotcoco.market;

import cn.hotcoco.api.sql.*;

import java.sql.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** 每笔测试事务使用独立 SQLite 连接，在并发调用时也走真实的冲突和回滚路径。 */
final class TestDatabase implements SqlDatabase {
    private final String url;
    TestDatabase(String path) { url = "jdbc:sqlite:" + path + "?busy_timeout=15000"; }
    @Override
    public Dialect dialect() {
        return Dialect.SQLITE;
    }
    @Override
    public boolean enabled() {
        return true;
    }
    @Override
    public String table(String name) {
        return "test_market_" + name;
    }
    @Override
    public <T> CompletableFuture<T> transaction(Transaction<T> action) {
        try (var connection = DriverManager.getConnection(url)) {
            connection.setAutoCommit(false);
            try {
                var result = action.run(new Session(connection));
                connection.commit();
                return CompletableFuture.completedFuture(result);
            } catch (Exception failure) {
                connection.rollback();
                throw failure;
            }
        } catch (Exception failure) {
            return CompletableFuture.failedFuture(failure);
        }
    }
    @Override
    public CompletableFuture<Integer> update(String sql, Object... values) {
        return transaction(tx -> tx.update(sql, values));
    }
    @Override
    public <T> CompletableFuture<List<T>> query(String sql, RowMapper<T> mapper, Object... values) {
        return transaction(tx -> tx.query(sql, mapper, values));
    }
    @Override
    public <T> CompletableFuture<Optional<T>> queryOne(String sql, RowMapper<T> mapper, Object... values) {
        return transaction(tx -> tx.queryOne(sql, mapper, values));
    }
    private record Session(Connection connection) implements SqlSession {
        PreparedStatement prepare(String sql, Object[] args) throws SQLException {
            var stmt = connection.prepareStatement(sql);
            for (int i = 0; i < args.length; ++i) stmt.setObject(i + 1, args[i]);
            return stmt;
        }
        @Override
        public int update(String sql, Object... args) throws SQLException {
            try (var statement = prepare(sql, args)) {
                return statement.executeUpdate();
            }
        }
        @Override
        public <T> List<T> query(String sql, RowMapper<T> read, Object... args) throws SQLException {
            List<T> rows = new ArrayList<>();
            try (var statement = prepare(sql, args); var result = statement.executeQuery()) {
                while (result.next()) rows.add(read.read(result));
            }
            return List.copyOf(rows);
        }
        @Override
        public <T> Optional<T> queryOne(String sql, RowMapper<T> read, Object... args) throws SQLException {
            var rows = query(sql, read, args);
            if (rows.size() > 1) throw new SQLException("too many rows");
            return rows.stream().findFirst();
        }
    }
}
