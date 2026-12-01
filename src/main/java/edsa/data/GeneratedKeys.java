package edsa.data;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;

/** Runs an INSERT and returns the id the database generated for the new row. */
final class GeneratedKeys {

    private GeneratedKeys() {
    }

    static long insert(JdbcTemplate jdbc, String sql, Object... arguments) {
        KeyHolder keys = new GeneratedKeyHolder();
        jdbc.update(connection -> {
            var statement = connection.prepareStatement(sql, new String[] {"id"});
            for (int i = 0; i < arguments.length; i++) {
                statement.setObject(i + 1, arguments[i]);
            }
            return statement;
        }, keys);
        Number id = keys.getKey();
        if (id == null) {
            throw new IllegalStateException("the row was not stored");
        }
        return id.longValue();
    }
}
