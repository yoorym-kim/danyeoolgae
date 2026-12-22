package db.migration;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * session_metrics를 세션당 한 행에서 (세션, 반려동물)당 한 행으로 바꾼다.
 * V4의 UNIQUE(session_id)는 이름을 지정하지 않아 DB마다 이름이 달라서, 이름을 조회해 지운다. 기존 행은 그대로 둔다.
 */
public class V8__metrics_per_pet extends BaseJavaMigration {
    @Override
    public void migrate(Context context) throws Exception {
        try (Statement st = context.getConnection().createStatement()) {
            // H2는 외래 키가 UNIQUE의 인덱스를 같이 쓰면 제약을 지워도 유일성이 남으므로, 외래 키를 지웠다가 다시 건다.
            drop(st, "FOREIGN KEY");
            drop(st, "UNIQUE");
            st.execute("ALTER TABLE session_metrics ADD CONSTRAINT uq_metrics_session_pet UNIQUE (session_id, pet_id)");
            st.execute("ALTER TABLE session_metrics ADD CONSTRAINT fk_metrics_session FOREIGN KEY (session_id) REFERENCES sessions(id)");
        }
    }

    /** session_id 한 열에 걸린 해당 종류의 제약 하나를 지운다. */
    private void drop(Statement st, String type) throws SQLException {
        List<String> names = new ArrayList<>();
        try (ResultSet rs = st.executeQuery(
            "select tc.constraint_name from information_schema.table_constraints tc"
                + " join information_schema.key_column_usage k on k.constraint_name = tc.constraint_name"
                + " and k.table_schema = tc.table_schema and k.table_name = tc.table_name"
                + " where lower(tc.table_name) = 'session_metrics' and tc.constraint_type = '" + type + "'"
                + " and lower(k.column_name) = 'session_id' and lower(tc.table_schema) = lower(current_schema)")) {
            while (rs.next()) names.add(rs.getString(1));
        }
        if (names.size() != 1) throw new IllegalStateException("session_metrics(session_id)의 " + type + " 제약을 찾지 못했습니다: " + names);
        st.execute("ALTER TABLE session_metrics DROP CONSTRAINT \"" + names.get(0) + "\"");
    }
}
