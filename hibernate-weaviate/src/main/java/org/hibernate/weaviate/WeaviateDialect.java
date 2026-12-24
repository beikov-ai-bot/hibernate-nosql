/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate;

import com.google.gson.JsonPrimitive;
import jakarta.persistence.GenerationType;
import org.hibernate.LockOptions;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.boot.model.FunctionContributions;
import org.hibernate.boot.model.TypeContributions;
import org.hibernate.cfg.FetchSettings;
import org.hibernate.weaviate.internal.WeaviateArrayContainsFunction;
import org.hibernate.weaviate.internal.WeaviateArrayIncludesFunction;
import org.hibernate.weaviate.internal.WeaviateArrayIntersectsFunction;
import org.hibernate.weaviate.internal.WeaviateArrayJdbcType;
import org.hibernate.weaviate.internal.WeaviateFloatVectorJdbcType;
import org.hibernate.weaviate.internal.WeaviateForeignKeyExporter;
import org.hibernate.weaviate.internal.WeaviateIndexExporter;
import org.hibernate.weaviate.internal.WeaviateSqlAstTranslator;
import org.hibernate.weaviate.internal.WeaviateTableExporter;
import org.hibernate.weaviate.internal.TimeUtcAsJdbcTimeJdbcType;
import org.hibernate.weaviate.internal.UuidAsVarcharJdbcType;
import org.hibernate.weaviate.jdbc.WeaviateJsonHelper;
import org.hibernate.weaviate.jdbc.WeaviateStatementDefinition;
import org.hibernate.weaviate.jdbc.WeaviateTruncateCollection;
import org.hibernate.dialect.DatabaseVersion;
import org.hibernate.dialect.Dialect;
import org.hibernate.dialect.SimpleDatabaseVersion;
import org.hibernate.dialect.array.spi.ArraySupport;
import org.hibernate.dialect.function.array.ArrayConstructorFunction;
import org.hibernate.dialect.identifier.spi.IdentifierHelperBuildRequest;
import org.hibernate.dialect.lock.internal.NoLockingSupport;
import org.hibernate.dialect.lock.spi.LockingClauseStrategy;
import org.hibernate.dialect.lock.spi.LockingSupport;
import org.hibernate.dialect.schema.spi.TruncateMode;
import org.hibernate.dialect.schema.spi.TruncateRequest;
import org.hibernate.dialect.sql.ast.spi.OptionalTableUpdateOperationRequest;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslatorFactory;
import org.hibernate.dialect.sql.ast.spi.StandardSqlAstTranslatorFactory;
import org.hibernate.dialect.type.spi.TimeZoneSupport;
import org.hibernate.engine.jdbc.dialect.spi.DialectResolutionInfo;
import org.hibernate.engine.jdbc.env.spi.IdentifierCaseStrategy;
import org.hibernate.engine.jdbc.env.spi.IdentifierHelper;
import org.hibernate.mapping.ForeignKey;
import org.hibernate.mapping.Index;
import org.hibernate.mapping.Table;
import org.hibernate.query.sqm.function.SqmFunctionRegistry;
import org.hibernate.query.sqm.produce.function.StandardArgumentsValidators;
import org.hibernate.query.sqm.produce.function.StandardFunctionReturnTypeResolvers;
import org.hibernate.service.ServiceRegistry;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.ast.spi.model.OptionalTableUpdate;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.tool.schema.spi.Exporter;
import org.hibernate.type.BasicArrayType;
import org.hibernate.type.BasicType;
import org.hibernate.type.BasicTypeRegistry;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.spi.JavaTypeRegistry;
import org.hibernate.type.descriptor.jdbc.ArrayJdbcType;
import org.hibernate.type.descriptor.jdbc.spi.JdbcTypeRegistry;
import org.hibernate.type.descriptor.sql.internal.DdlTypeImpl;
import org.hibernate.type.descriptor.sql.spi.DdlTypeRegistry;
import org.hibernate.type.spi.TypeConfiguration;
import org.hibernate.vector.internal.VectorArgumentTypeResolver;
import org.hibernate.vector.internal.VectorArgumentValidator;

import java.sql.SQLException;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static java.lang.Integer.parseInt;
import static org.hibernate.dialect.lock.internal.NonLockingClauseStrategy.NON_CLAUSE_STRATEGY;
import static org.hibernate.type.SqlTypes.BINARY;
import static org.hibernate.type.SqlTypes.BLOB;
import static org.hibernate.type.SqlTypes.CHAR;
import static org.hibernate.type.SqlTypes.CLOB;
import static org.hibernate.type.SqlTypes.DATE;
import static org.hibernate.type.SqlTypes.DECIMAL;
import static org.hibernate.type.SqlTypes.DOUBLE;
import static org.hibernate.type.SqlTypes.FLOAT;
import static org.hibernate.type.SqlTypes.NCHAR;
import static org.hibernate.type.SqlTypes.NCLOB;
import static org.hibernate.type.SqlTypes.NVARCHAR;
import static org.hibernate.type.SqlTypes.REAL;
import static org.hibernate.type.SqlTypes.TIME;
import static org.hibernate.type.SqlTypes.TIMESTAMP;
import static org.hibernate.type.SqlTypes.TIMESTAMP_UTC;
import static org.hibernate.type.SqlTypes.TIMESTAMP_WITH_TIMEZONE;
import static org.hibernate.type.SqlTypes.TIME_WITH_TIMEZONE;
import static org.hibernate.type.SqlTypes.VARBINARY;
import static org.hibernate.type.SqlTypes.VARCHAR;
import static org.hibernate.type.SqlTypes.VECTOR;
import static org.hibernate.type.SqlTypes.VECTOR_FLOAT32;

/**
 * A dialect for the Weaviate vector database.
 * <p>
 * Weaviate has no query language, so the "SQL" this dialect produces is the JSON serialized form
 * of a {@link WeaviateStatementDefinition}.
 */
public class WeaviateDialect extends Dialect {

	private static final Pattern VERSION_PATTERN = Pattern.compile( "(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?.*" );
	private static final DatabaseVersion MINIMUM_VERSION = DatabaseVersion.make( 1, 32 );

	@SuppressWarnings("unused")
	public WeaviateDialect() {
		this( MINIMUM_VERSION );
	}

	public WeaviateDialect(DialectResolutionInfo info) {
		this( determineVersion( info ) );
	}

	public WeaviateDialect(DatabaseVersion version) {
		super( version );
	}

	@Override
	protected DatabaseVersion getMinimumSupportedVersion() {
		return MINIMUM_VERSION;
	}

	@Override
	public DatabaseVersion determineDatabaseVersion(DialectResolutionInfo info) {
		return determineVersion( info );
	}

	protected static DatabaseVersion determineVersion(DialectResolutionInfo info) {
		String versionString = null;
		if ( info.getDatabaseMetadata() != null ) {
			try {
				versionString = info.getDatabaseMetadata().getDatabaseProductVersion();
			}
			catch (SQLException ex) {
				// Ignore
			}
		}
		return versionString != null ? parseVersion( versionString ) : info.makeCopyOrDefault( MINIMUM_VERSION );
	}

	public static DatabaseVersion parseVersion(String versionString) {
		final Matcher matcher = VERSION_PATTERN.matcher( versionString == null ? "" : versionString );
		if ( matcher.matches() ) {
			return new SimpleDatabaseVersion(
					parseInt( matcher.group( 1 ) ),
					matcher.group( 2 ) == null ? 0 : parseInt( matcher.group( 2 ) ),
					matcher.group( 3 ) == null ? 0 : parseInt( matcher.group( 3 ) )
			);
		}
		return MINIMUM_VERSION;
	}

	@Override
	protected void contributeDefaultProperties(java.util.Properties properties) {
		super.contributeDefaultProperties( properties );
		// This essentially disables joins in regular find queries
		properties.setProperty( FetchSettings.MAX_FETCH_DEPTH, "-1" );
	}

	@Override
	public void contributeTypes(TypeContributions typeContributions, ServiceRegistry serviceRegistry) {
		super.contributeTypes( typeContributions, serviceRegistry );

		final TypeConfiguration typeConfiguration = typeContributions.getTypeConfiguration();
		final JavaTypeRegistry javaTypeRegistry = typeConfiguration.getJavaTypeRegistry();
		final JdbcTypeRegistry jdbcTypeRegistry = typeConfiguration.getJdbcTypeRegistry();
		final DdlTypeRegistry ddlTypeRegistry = typeConfiguration.getDdlTypeRegistry();
		final BasicTypeRegistry basicTypeRegistry = typeConfiguration.getBasicTypeRegistry();

		typeContributions.contributeJdbcType( UuidAsVarcharJdbcType.INSTANCE );

		// The generic vector type is a dense 32-bit float vector
		final ArrayJdbcType genericVectorJdbcType = new WeaviateFloatVectorJdbcType(
				jdbcTypeRegistry.getDescriptor( FLOAT ),
				VECTOR
		);
		typeContributions.contributeJdbcType( genericVectorJdbcType );
		final ArrayJdbcType floatVectorJdbcType = new WeaviateFloatVectorJdbcType(
				jdbcTypeRegistry.getDescriptor( FLOAT ),
				VECTOR_FLOAT32
		);
		typeContributions.contributeJdbcType( floatVectorJdbcType );

		final BasicType<Float> floatBasicType = basicTypeRegistry.resolve( StandardBasicTypes.FLOAT );
		final JavaType<float[]> floatArrayJavaType = javaTypeRegistry.resolveDescriptor( float[].class );
		basicTypeRegistry.register(
				new BasicArrayType<>( floatBasicType, genericVectorJdbcType, floatArrayJavaType ),
				StandardBasicTypes.VECTOR.getName()
		);
		basicTypeRegistry.register(
				new BasicArrayType<>( floatBasicType, floatVectorJdbcType, floatArrayJavaType ),
				StandardBasicTypes.VECTOR_FLOAT32.getName()
		);
		ddlTypeRegistry.addDescriptor( new DdlTypeImpl( VECTOR, "float_vector", this ) );
		ddlTypeRegistry.addDescriptor( new DdlTypeImpl( VECTOR_FLOAT32, "float_vector", this ) );

		jdbcTypeRegistry.addDescriptor( TimeUtcAsJdbcTimeJdbcType.INSTANCE );

		// Since the elements of a binary or temporal array are strings, they have to be properly handled when reading from JDBC
		jdbcTypeRegistry.addTypeConstructor( WeaviateArrayJdbcType.WeaviateArrayJdbcTypeConstructor.INSTANCE );
	}

	@Override
	public void initializeFunctionRegistry(FunctionContributions functionContributions) {
		super.initializeFunctionRegistry( functionContributions );
		final TypeConfiguration typeConfiguration = functionContributions.getTypeConfiguration();
		final BasicTypeRegistry basicTypeRegistry = typeConfiguration.getBasicTypeRegistry();
		final SqmFunctionRegistry functionRegistry = functionContributions.getFunctionRegistry();
		final BasicType<Double> doubleType = basicTypeRegistry.resolve( StandardBasicTypes.DOUBLE );
		// The distance functions that match the distance metrics that Weaviate supports
		registerVectorDistanceFunction( functionRegistry, "cosine_distance", doubleType );
		registerVectorDistanceFunction( functionRegistry, "euclidean_distance", doubleType );
		registerVectorDistanceFunction( functionRegistry, "euclidean_squared_distance", doubleType );
		functionRegistry.registerAlternateKey( "l2_distance", "euclidean_distance" );
		registerVectorDistanceFunction( functionRegistry, "l1_distance", doubleType );
		functionRegistry.registerAlternateKey( "taxicab_distance", "l1_distance" );
		registerVectorDistanceFunction( functionRegistry, "negative_inner_product", doubleType );
		registerVectorDistanceFunction( functionRegistry, "inner_product", doubleType );
		registerVectorDistanceFunction( functionRegistry, "hamming_distance", doubleType );

		functionRegistry.register( "array", new ArrayConstructorFunction( false, false ) );
		functionRegistry.register( "array_list", new ArrayConstructorFunction( true, false ) );
		functionRegistry.register( "array_contains", new WeaviateArrayContainsFunction( typeConfiguration ) );
		functionRegistry.register( "array_contains_nullable", new WeaviateArrayContainsFunction( typeConfiguration ) );
		functionRegistry.register( "array_includes", new WeaviateArrayIncludesFunction( typeConfiguration ) );
		functionRegistry.register( "array_includes_nullable", new WeaviateArrayIncludesFunction( typeConfiguration ) );
		functionRegistry.register( "array_intersects", new WeaviateArrayIntersectsFunction( typeConfiguration ) );
		functionRegistry.register( "array_intersects_nullable", new WeaviateArrayIntersectsFunction( typeConfiguration ) );
	}

	private void registerVectorDistanceFunction(
			SqmFunctionRegistry functionRegistry,
			String functionName,
			BasicType<?> returnType) {
		functionRegistry.namedDescriptorBuilder( functionName )
				.setArgumentsValidator( StandardArgumentsValidators.composite(
						StandardArgumentsValidators.exactly( 2 ),
						VectorArgumentValidator.INSTANCE
				) )
				.setArgumentTypeResolver( VectorArgumentTypeResolver.INSTANCE )
				.setReturnTypeResolver( StandardFunctionReturnTypeResolvers.invariant( returnType ) )
				.register();
	}

	@Override
	public LockingClauseStrategy getLockingClauseStrategy(QuerySpec querySpec, LockOptions lockOptions) {
		return NON_CLAUSE_STRATEGY;
	}

	@Override
	public int getMaxIdentifierLength() {
		// The name of a collection or property is a GraphQL name of at most 231 characters
		return 231;
	}

	@Override
	protected String columnType(int sqlTypeCode) {
		// The data types of Weaviate
		return switch ( sqlTypeCode ) {
			case SqlTypes.BOOLEAN, SqlTypes.BIT -> "boolean";
			case SqlTypes.TINYINT, SqlTypes.SMALLINT, SqlTypes.INTEGER, SqlTypes.BIGINT -> "int";
			case REAL, FLOAT, DOUBLE, SqlTypes.NUMERIC, DECIMAL -> "number";
			case CHAR, VARCHAR, NCHAR, NVARCHAR, CLOB, NCLOB -> "text";
			case DATE, TIME, TIMESTAMP, TIMESTAMP_UTC, TIME_WITH_TIMEZONE, TIMESTAMP_WITH_TIMEZONE -> "date";
			case BINARY, VARBINARY, BLOB -> "blob";
			case SqlTypes.UUID -> "uuid";
			default -> super.columnType( sqlTypeCode );
		};
	}

	@Override
	public String getArrayTypeName(String javaElementTypeName, String elementTypeName, Integer maxLength) {
		// Weaviate has no array of binary data, so the elements are stored as Base64 encoded strings
		return ( "blob".equals( elementTypeName ) ? "text" : elementTypeName ) + "[]";
	}

	@Override
	public TimeZoneSupport getTimeZoneSupport() {
		return TimeZoneSupport.NORMALIZE;
	}

	@Override
	public void appendLiteral(SqlAppender appender, String literal) {
		// Literals are rendered into JSON
		appender.appendSql( new JsonPrimitive( literal ).toString() );
	}

	@Override
	public void appendBinaryLiteral(SqlAppender appender, byte[] bytes) {
		throw new UnsupportedOperationException( "Weaviate does not support binary literals" );
	}

	@Override
	public void appendUUIDLiteral(SqlAppender appender, UUID literal) {
		appendLiteral( appender, literal.toString() );
	}

	@Override
	public Exporter<Table> getTableExporter() {
		return WeaviateTableExporter.INSTANCE;
	}

	@Override
	public Exporter<Index> getIndexExporter() {
		return WeaviateIndexExporter.INSTANCE;
	}

	@Override
	public Exporter<ForeignKey> getForeignKeyExporter() {
		return WeaviateForeignKeyExporter.INSTANCE;
	}

	@Override
	public GenerationType getNativeValueGenerationStrategy() {
		// Weaviate can't generate ids, so there is no native strategy. Only assigned ids are supported
		return GenerationType.UUID;
	}

	@Override
	public LockingSupport getLockingSupport() {
		return NoLockingSupport.NO_LOCKING_SUPPORT;
	}

	@Override
	public IdentifierHelper buildIdentifierHelper(IdentifierHelperBuildRequest request) {
		final var builder = request.builder();
		final var jdbcMetadata = request.jdbcMetadata();
		final var keywordSupport = request.keywordSupport();
		builder.setUnquotedCaseStrategy( IdentifierCaseStrategy.MIXED );
		builder.setQuotedCaseStrategy( jdbcMetadata.getQuotedIdentifierCaseStrategy() );
		builder.applyReservedWords( keywordSupport.getKeywords() );
		builder.applyReservedWords(
				jdbcMetadata.getSqlKeywords().stream()
						.filter( keywordSupport::acceptsJdbcKeyword )
						.toList()
		);
		builder.setNameQualifierSupport( request.nameQualifierSupport() );
		return builder.build();
	}

	@Override
	public TruncateMode truncateMode() {
		return TruncateMode.PER_TABLE;
	}

	@Override
	public List<String> renderCommands(TruncateRequest request) {
		return request.tableNames().stream()
				.map( tableName -> WeaviateJsonHelper.serializeDefinition( new WeaviateTruncateCollection( tableName ) ) )
				.toList();
	}

	@Override
	public ArraySupport getArraySupport() {
		return ArraySupport.STANDARD;
	}

	@Override
	public boolean supportsOnDeleteAction(OnDeleteAction action) {
		return action != OnDeleteAction.CASCADE && super.supportsOnDeleteAction( action );
	}

	@Override
	public MutationOperation createOptionalTableUpdateOperation(OptionalTableUpdateOperationRequest request) {
		final OptionalTableUpdate optionalTableUpdate = request.update();
		return new WeaviateSqlAstTranslator<>(
				new SqlAstTranslationRequest.ModelMutation<>( request.sessionFactory(), optionalTableUpdate )
		).createUpsertOperation( optionalTableUpdate );
	}

	@Override
	public SqlAstTranslatorFactory getSqlAstTranslatorFactory() {
		return new StandardSqlAstTranslatorFactory() {
			@Override
			protected <S extends Statement, O extends JdbcOperation> SqlAstTranslator<O> createTranslator(
					SqlAstTranslationRequest<S, O> request) {
				return new WeaviateSqlAstTranslator<>( request );
			}
		};
	}
}
