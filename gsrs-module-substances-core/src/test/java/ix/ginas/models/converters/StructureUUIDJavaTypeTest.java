package ix.ginas.models.converters;

import ix.core.models.Structure;
import oracle.jdbc.OracleCallableStatement;
import oracle.jdbc.OraclePreparedStatement;
import org.hibernate.annotations.JavaType;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.H2Dialect;
import org.hibernate.dialect.MySQLDialect;
import org.hibernate.dialect.OracleDialect;
import org.hibernate.dialect.PostgreSQLDialect;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeIndicators;
import org.hibernate.type.descriptor.jdbc.BinaryJdbcType;
import org.hibernate.type.descriptor.jdbc.VarcharJdbcType;
import org.junit.jupiter.api.Test;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.Types;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class StructureUUIDJavaTypeTest {
    private static final UUID ID = UUID.fromString("b2fe2ce0-27a2-4371-9a03-968eed009c51");
    private final StructureUUIDJavaType javaType = new StructureUUIDJavaType();

    @Test
    void structureAloneUsesScopedJavaType() throws Exception {
        assertEquals(StructureUUIDJavaType.class, Structure.class.getField("id").getAnnotation(JavaType.class).value());
    }

    @Test
    void oracleUsesCustomTypeAndOtherDialectsKeepTheirConfiguredUuidType() {
        JdbcTypeIndicators indicators = mock(JdbcTypeIndicators.class);
        when(indicators.getDialect()).thenReturn(new OracleDialect());
        assertSame(StructureOracleCharJdbcType.INSTANCE, javaType.getRecommendedJdbcType(indicators));
        assertSame(StructureOracleCharJdbcType.INSTANCE,
                StructureOracleCharJdbcType.INSTANCE.resolveIndicatedType(indicators, javaType));

        for (Dialect dialect : new Dialect[]{new H2Dialect(), new PostgreSQLDialect(), new MySQLDialect()}) {
            when(indicators.getDialect()).thenReturn(dialect);
            when(indicators.getPreferredSqlTypeCodeForUuid()).thenReturn(Types.VARCHAR);
            when(indicators.getJdbcType(Types.VARCHAR)).thenReturn(VarcharJdbcType.INSTANCE);
            assertSame(VarcharJdbcType.INSTANCE, javaType.getRecommendedJdbcType(indicators));
            when(indicators.getPreferredSqlTypeCodeForUuid()).thenReturn(Types.BINARY);
            when(indicators.getJdbcType(Types.BINARY)).thenReturn(BinaryJdbcType.INSTANCE);
            assertSame(BinaryJdbcType.INSTANCE, javaType.getRecommendedJdbcType(indicators));
        }
    }

    @Test
    void normalVarcharBindingRemainsUnpadded() throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        VarcharJdbcType.INSTANCE.getBinder(javaType).bind(statement, ID, 1, mock(WrapperOptions.class));
        verify(statement).setString(1, ID.toString());
    }

    @Test
    void oracleBindingUsesFixedCharForEveryUseAndRoundTripsExistingUuid() throws Exception {
        WrapperOptions options = mock(WrapperOptions.class);
        ValueBinder<UUID> binder = StructureOracleCharJdbcType.INSTANCE.getBinder(javaType);
        PreparedStatement insert = mock(PreparedStatement.class);
        PreparedStatement update = mock(PreparedStatement.class);
        PreparedStatement query = mock(PreparedStatement.class);
        CallableStatement callable = mock(CallableStatement.class);
        OraclePreparedStatement oracleInsert = mock(OraclePreparedStatement.class);
        OraclePreparedStatement oracleUpdate = mock(OraclePreparedStatement.class);
        OraclePreparedStatement oracleQuery = mock(OraclePreparedStatement.class);
        OracleCallableStatement oracleCallable = mock(OracleCallableStatement.class);
        when(insert.unwrap(OraclePreparedStatement.class)).thenReturn(oracleInsert);
        when(update.unwrap(OraclePreparedStatement.class)).thenReturn(oracleUpdate);
        when(query.unwrap(OraclePreparedStatement.class)).thenReturn(oracleQuery);
        when(callable.unwrap(OracleCallableStatement.class)).thenReturn(oracleCallable);

        binder.bind(insert, ID, 1, options);
        binder.bind(update, ID, 2, options);
        binder.bind(query, ID, 1, options);
        binder.bind(callable, ID, "id", options);
        verify(oracleInsert).setFixedCHAR(1, ID.toString());
        verify(oracleUpdate).setFixedCHAR(2, ID.toString());
        verify(oracleQuery).setFixedCHAR(1, ID.toString());
        verify(oracleCallable).setFixedCHAR("id", ID.toString());
        verify(insert, never()).setString(anyInt(), anyString());
        assertEquals(ID, javaType.wrap(ID + "    ", options));
        assertEquals(ID.toString(), javaType.unwrap(ID, String.class, options));

        binder.bind(insert, null, 3, options);
        verify(insert).setNull(3, Types.CHAR);
    }

    @Test
    void customBinderNeverTruncatesLongerValues() throws Exception {
        var strings = org.hibernate.type.descriptor.java.StringJavaType.INSTANCE;
        var binder = StructureOracleCharJdbcType.INSTANCE.getBinder(strings);
        var statement = mock(PreparedStatement.class);
        var oracleStatement = mock(OraclePreparedStatement.class);
        when(statement.unwrap(OraclePreparedStatement.class)).thenReturn(oracleStatement);
        String longer = "x".repeat(41);
        binder.bind(statement, longer, 1, mock(WrapperOptions.class));
        verify(oracleStatement).setFixedCHAR(1, longer);
    }

    @Test
    void oracleWrapperFailureIsNotSilentlyIgnored() throws Exception {
        PreparedStatement statement = mock(PreparedStatement.class);
        when(statement.unwrap(OraclePreparedStatement.class)).thenThrow(new java.sql.SQLException("not an Oracle statement"));
        assertThrows(java.sql.SQLException.class, () -> StructureOracleCharJdbcType.INSTANCE.getBinder(javaType)
                .bind(statement, ID, 1, mock(WrapperOptions.class)));
        verify(statement, never()).setString(anyInt(), anyString());
    }
}
