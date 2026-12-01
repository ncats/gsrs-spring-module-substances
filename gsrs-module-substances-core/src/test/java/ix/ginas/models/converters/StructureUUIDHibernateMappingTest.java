package ix.ginas.models.converters;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OptimisticLockException;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import oracle.jdbc.OraclePreparedStatement;
import org.h2.jdbcx.JdbcDataSource;
import org.hibernate.SessionFactory;
import org.hibernate.annotations.JavaType;
import org.hibernate.boot.MetadataSources;
import org.hibernate.boot.registry.StandardServiceRegistry;
import org.hibernate.boot.registry.StandardServiceRegistryBuilder;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.Statement;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import javax.sql.DataSource;

import static org.junit.jupiter.api.Assertions.*;

class StructureUUIDHibernateMappingTest {
    private static final UUID ID = UUID.fromString("b2fe2ce0-27a2-4371-9a03-968eed009c51");

    @Test
    void oracleDialectUsesMappingForCharAndVarcharStructureColumns() throws Exception {
        exerciseMapping("char(40)", "structure_uuid_char", true);
        exerciseMapping("varchar(40)", "structure_uuid_varchar", false);
    }

    private void exerciseMapping(String idType, String database, boolean fixedColumn) throws Exception {
        JdbcDataSource source = new JdbcDataSource();
        List<String> fixedCharValues = new ArrayList<>();
        source.setURL("jdbc:h2:mem:" + database + ";MODE=Oracle;DB_CLOSE_DELAY=-1");
        try (Connection connection = source.getConnection(); Statement sql = connection.createStatement()) {
            sql.execute("create table struct_test (id " + idType + " primary key, version bigint, name varchar(100))");
            sql.execute("create table owner_test (id integer primary key, structure_id varchar(36))");
        }

        StandardServiceRegistry registry = new StandardServiceRegistryBuilder()
                .applySetting("hibernate.connection.datasource", simulatedOracleDataSource(source, fixedCharValues))
                .applySetting("hibernate.dialect", "org.hibernate.dialect.OracleDialect")
                .applySetting("hibernate.boot.allow_jdbc_metadata_access", "false")
                .build();
        try (SessionFactory factory = new MetadataSources(registry)
                .addAnnotatedClass(StructureRow.class)
                .addAnnotatedClass(OwnerRow.class)
                .buildMetadata().buildSessionFactory()) {
            factory.inTransaction(session -> {
                StructureRow structure = new StructureRow();
                structure.id = ID;
                structure.name = "first";
                session.persist(structure);
                session.flush();
                structure.name = "second";
                session.flush();
                assertEquals(1L, structure.version);
                OwnerRow owner = new OwnerRow();
                owner.id = 1;
                owner.structure = structure;
                session.persist(owner);
            });
            try (Connection connection = source.getConnection(); Statement sql = connection.createStatement();
                 var rows = sql.executeQuery("select id, length(id), version from struct_test")) {
                assertTrue(rows.next());
                assertEquals(ID.toString(), rows.getString(1).trim());
                assertEquals(fixedColumn ? 40 : 36, rows.getInt(2));
                assertEquals(1L, rows.getLong(3));
            }
            try (Connection connection = source.getConnection(); Statement sql = connection.createStatement();
                 var rows = sql.executeQuery("select structure_id from owner_test")) {
                assertTrue(rows.next());
                assertEquals(ID.toString(), rows.getString(1));
            }
            factory.inTransaction(session -> {
                assertEquals("second", session.find(StructureRow.class, ID).name);
                session.clear();
                assertEquals(ID, session.createQuery("select s from StructureRow s where s.id = :id", StructureRow.class)
                        .setParameter("id", ID).getSingleResult().id);
                session.clear();
                StructureRow associated = session.find(OwnerRow.class, 1).structure;
                assertEquals(ID, associated.id);
                assertEquals("second", associated.name);
            });
            assertTrue(fixedCharValues.size() >= 5, "insert, update, association and both lookup paths must use the mapping");
            assertTrue(fixedCharValues.stream().allMatch(ID.toString()::equals));

            try (var session = factory.openSession()) {
                var transaction = session.beginTransaction();
                StructureRow stale = session.find(StructureRow.class, ID);
                try (Connection connection = source.getConnection(); Statement sql = connection.createStatement()) {
                    assertEquals(1, sql.executeUpdate("update struct_test set version = version + 1"));
                }
                stale.name = "stale";
                assertThrows(OptimisticLockException.class, session::flush);
                transaction.rollback();
            }
        } finally {
            StandardServiceRegistryBuilder.destroy(registry);
        }
    }

    // H2 cannot implement Oracle's wire protocol. This adapter exercises
    // Hibernate's mapping paths, not Oracle's fixed-CHAR comparison semantics.
    private static DataSource simulatedOracleDataSource(DataSource source, List<String> fixedCharValues) {
        return (DataSource) Proxy.newProxyInstance(DataSource.class.getClassLoader(), new Class<?>[]{DataSource.class},
                (proxy, method, args) -> {
                    Object result = invoke(method, source, args);
                    if (result instanceof Connection connection) {
                        return Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[]{Connection.class},
                                (p, m, a) -> {
                                    Object value = invoke(m, connection, a);
                                    if (value instanceof PreparedStatement statement) {
                                        return simulatedOracleStatement(statement, fixedCharValues);
                                    }
                                    return value;
                                });
                    }
                    return result;
                });
    }

    private static PreparedStatement simulatedOracleStatement(PreparedStatement statement, List<String> fixedCharValues) {
        OraclePreparedStatement oracle = (OraclePreparedStatement) Proxy.newProxyInstance(
                OraclePreparedStatement.class.getClassLoader(), new Class<?>[]{OraclePreparedStatement.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("setFixedCHAR") && args[0] instanceof Integer) {
                        fixedCharValues.add((String) args[1]);
                        statement.setString((Integer) args[0], (String) args[1]);
                        return null;
                    }
                    throw new UnsupportedOperationException(method.toString());
                });
        return (PreparedStatement) Proxy.newProxyInstance(PreparedStatement.class.getClassLoader(),
                new Class<?>[]{PreparedStatement.class}, (proxy, method, args) -> {
                    if (method.getName().equals("unwrap") && args[0] == OraclePreparedStatement.class) {
                        return oracle;
                    }
                    return invoke(method, statement, args);
                });
    }

    private static Object invoke(java.lang.reflect.Method method, Object target, Object[] args) throws Throwable {
        try {
            return method.invoke(target, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    @Entity(name = "StructureRow")
    @Table(name = "struct_test")
    public static class StructureRow {
        @Id
        @JavaType(StructureUUIDJavaType.class)
        @Column(length = 40)
        public UUID id;
        @Version
        public long version;
        public String name;
    }

    @Entity(name = "OwnerRow")
    @Table(name = "owner_test")
    public static class OwnerRow {
        @Id
        public int id;
        @ManyToOne
        @JoinColumn(name = "structure_id")
        public StructureRow structure;
    }
}
