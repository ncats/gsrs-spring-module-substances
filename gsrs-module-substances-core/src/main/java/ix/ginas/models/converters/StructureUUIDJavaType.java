package ix.ginas.models.converters;

import org.hibernate.dialect.OracleDialect;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.descriptor.jdbc.JdbcTypeIndicators;

/**
 * Keeps the normal UUID mapping on other databases while adapting the legacy
 * Oracle ix_core_structure.id CHAR(40) mapping.
 */
public class StructureUUIDJavaType extends TrimmedUUIDJavaType {
    @Override
    public JdbcType getRecommendedJdbcType(JdbcTypeIndicators indicators) {
        return indicators.getDialect() instanceof OracleDialect
                ? StructureOracleCharJdbcType.INSTANCE
                : super.getRecommendedJdbcType(indicators);
    }
}
