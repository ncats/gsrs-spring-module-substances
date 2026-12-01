package ix.ginas.models.converters;

import oracle.jdbc.OracleCallableStatement;
import oracle.jdbc.OraclePreparedStatement;
import org.hibernate.type.descriptor.ValueBinder;
import org.hibernate.type.descriptor.WrapperOptions;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.jdbc.BasicBinder;
import org.hibernate.type.descriptor.jdbc.CharJdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeIndicators;

import java.sql.CallableStatement;
import java.sql.PreparedStatement;
import java.sql.SQLException;

/**
 * Oracle's setString binds VARCHAR. Fixed CHAR binding preserves Oracle's
 * blank-padded comparison semantics without storing spaces in VARCHAR keys.
 */
public class StructureOracleCharJdbcType extends CharJdbcType {
    public static final StructureOracleCharJdbcType INSTANCE = new StructureOracleCharJdbcType();
    @Override
    public JdbcType resolveIndicatedType(JdbcTypeIndicators indicators, JavaType<?> domainType) {
        return this;
    }

    @Override
    public <X> ValueBinder<X> getBinder(JavaType<X> javaType) {
        return new BasicBinder<>(javaType, this) {
            @Override
            protected void doBind(PreparedStatement statement, X value, int index, WrapperOptions options)
                    throws SQLException {
                statement.unwrap(OraclePreparedStatement.class)
                        .setFixedCHAR(index, javaType.unwrap(value, String.class, options));
            }

            @Override
            protected void doBind(CallableStatement statement, X value, String name, WrapperOptions options)
                    throws SQLException {
                statement.unwrap(OracleCallableStatement.class)
                        .setFixedCHAR(name, javaType.unwrap(value, String.class, options));
            }
        };
    }
}
