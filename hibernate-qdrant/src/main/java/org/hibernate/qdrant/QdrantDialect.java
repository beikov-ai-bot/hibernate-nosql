/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant;

import com.google.gson.JsonPrimitive;
import jakarta.persistence.GenerationType;
import org.hibernate.LockOptions;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.boot.model.FunctionContributions;
import org.hibernate.boot.model.TypeContributions;
import org.hibernate.cfg.FetchSettings;
import org.hibernate.qdrant.internal.QdrantArrayContainsFunction;
import org.hibernate.qdrant.internal.QdrantArrayIncludesFunction;
import org.hibernate.qdrant.internal.QdrantArrayIntersectsFunction;
import org.hibernate.qdrant.internal.QdrantArrayJdbcType;
import org.hibernate.qdrant.internal.QdrantFloatVectorJdbcType;
import org.hibernate.qdrant.internal.QdrantSparseFloatVectorJdbcType;
import org.hibernate.qdrant.internal.QdrantUint8VectorJdbcType;
import org.hibernate.qdrant.internal.QdrantVectorArgumentValidator;
import org.hibernate.qdrant.internal.QdrantForeignKeyExporter;
import org.hibernate.qdrant.internal.QdrantIndexExporter;
import org.hibernate.qdrant.internal.QdrantSqlAstTranslator;
import org.hibernate.qdrant.internal.QdrantTableExporter;
import org.hibernate.qdrant.internal.TimeUtcAsJdbcTimeJdbcType;
import org.hibernate.qdrant.internal.UuidAsVarcharJdbcType;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;
import org.hibernate.qdrant.jdbc.QdrantStatementDefinition;
import org.hibernate.qdrant.jdbc.QdrantTruncateCollection;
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
import org.hibernate.vector.internal.SparseFloatVectorJavaType;
import org.hibernate.vector.internal.VectorArgumentTypeResolver;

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
import static org.hibernate.type.SqlTypes.VECTOR_FLOAT16;
import static org.hibernate.type.SqlTypes.VECTOR_FLOAT32;

/**
 * A dialect for the Qdrant vector database.
 * <p>
 * Qdrant is schemaless and has no query language, so the "SQL" this dialect produces is the JSON serialized form
 * of a {@link QdrantStatementDefinition}.
 */
public class QdrantDialect extends Dialect {

	private static final Pattern VERSION_PATTERN = Pattern.compile( "(\\d+)(?:\\.(\\d+))?(?:\\.(\\d+))?.*" );
	private static final DatabaseVersion MINIMUM_VERSION = DatabaseVersion.make( 1, 21 );

	@SuppressWarnings("unused")
	public QdrantDialect() {
		this( MINIMUM_VERSION );
	}

	public QdrantDialect(DialectResolutionInfo info) {
		this( determineVersion( info ) );
	}

	public QdrantDialect(DatabaseVersion version) {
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
		final ArrayJdbcType genericVectorJdbcType = new QdrantFloatVectorJdbcType(
				jdbcTypeRegistry.getDescriptor( FLOAT ),
				VECTOR
		);
		typeContributions.contributeJdbcType( genericVectorJdbcType );
		final ArrayJdbcType floatVectorJdbcType = new QdrantFloatVectorJdbcType(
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
		// A vector that stores every dimension as half-precision float. Qdrant transfers it as 32-bit floats
		final ArrayJdbcType float16VectorJdbcType = new QdrantFloatVectorJdbcType(
				jdbcTypeRegistry.getDescriptor( FLOAT ),
				VECTOR_FLOAT16
		);
		typeContributions.contributeJdbcType( float16VectorJdbcType );
		basicTypeRegistry.register(
				new BasicArrayType<>( floatBasicType, float16VectorJdbcType, floatArrayJavaType ),
				StandardBasicTypes.VECTOR_FLOAT16.getName()
		);
		ddlTypeRegistry.addDescriptor( new DdlTypeImpl( VECTOR_FLOAT16, "float16_vector", this ) );

		// A vector that stores every dimension as unsigned 8-bit integer, which is specific to Qdrant
		typeContributions.contributeJdbcType(
				new QdrantUint8VectorJdbcType( jdbcTypeRegistry.getDescriptor( SqlTypes.TINYINT ) )
		);
		ddlTypeRegistry.addDescriptor( new DdlTypeImpl( QdrantTypes.VECTOR_UINT8, "uint8_vector", this ) );

		// A sparse vector, which Qdrant manages separately from the dense vectors of a collection
		jdbcTypeRegistry.addTypeConstructor( QdrantSparseFloatVectorJdbcType.Constructor.INSTANCE );
		javaTypeRegistry.addDescriptor( SparseFloatVectorJavaType.INSTANCE );
		ddlTypeRegistry.addDescriptor( new DdlTypeImpl( SqlTypes.SPARSE_VECTOR_FLOAT32, "sparse_float_vector", this ) );

		ddlTypeRegistry.addDescriptor( new DdlTypeImpl( VECTOR, "float_vector", this ) );
		ddlTypeRegistry.addDescriptor( new DdlTypeImpl( VECTOR_FLOAT32, "float_vector", this ) );

		jdbcTypeRegistry.addDescriptor( TimeUtcAsJdbcTimeJdbcType.INSTANCE );

		// Since binary data is represented as hex coded string, it has to be properly handled when reading from JDBC
		jdbcTypeRegistry.addTypeConstructor( QdrantArrayJdbcType.QdrantArrayJdbcTypeConstructor.INSTANCE );
	}

	@Override
	public void initializeFunctionRegistry(FunctionContributions functionContributions) {
		super.initializeFunctionRegistry( functionContributions );
		final TypeConfiguration typeConfiguration = functionContributions.getTypeConfiguration();
		final BasicTypeRegistry basicTypeRegistry = typeConfiguration.getBasicTypeRegistry();
		final SqmFunctionRegistry functionRegistry = functionContributions.getFunctionRegistry();
		final BasicType<Double> doubleType = basicTypeRegistry.resolve( StandardBasicTypes.DOUBLE );
		// The distance functions that match the distance metrics that Qdrant supports
		registerVectorDistanceFunction( functionRegistry, "cosine_distance", doubleType );
		registerVectorDistanceFunction( functionRegistry, "euclidean_distance", doubleType );
		registerVectorDistanceFunction( functionRegistry, "euclidean_squared_distance", doubleType );
		functionRegistry.registerAlternateKey( "l2_distance", "euclidean_distance" );
		registerVectorDistanceFunction( functionRegistry, "l1_distance", doubleType );
		functionRegistry.registerAlternateKey( "taxicab_distance", "l1_distance" );
		registerVectorDistanceFunction( functionRegistry, "negative_inner_product", doubleType );
		registerVectorDistanceFunction( functionRegistry, "inner_product", doubleType );

		functionRegistry.register( "array", new ArrayConstructorFunction( false, false ) );
		functionRegistry.register( "array_list", new ArrayConstructorFunction( true, false ) );
		functionRegistry.register( "array_contains", new QdrantArrayContainsFunction( typeConfiguration ) );
		functionRegistry.register( "array_contains_nullable", new QdrantArrayContainsFunction( typeConfiguration ) );
		functionRegistry.register( "array_includes", new QdrantArrayIncludesFunction( typeConfiguration ) );
		functionRegistry.register( "array_includes_nullable", new QdrantArrayIncludesFunction( typeConfiguration ) );
		functionRegistry.register( "array_intersects", new QdrantArrayIntersectsFunction( typeConfiguration ) );
		functionRegistry.register( "array_intersects_nullable", new QdrantArrayIntersectsFunction( typeConfiguration ) );
	}

	private void registerVectorDistanceFunction(
			SqmFunctionRegistry functionRegistry,
			String functionName,
			BasicType<?> returnType) {
		functionRegistry.namedDescriptorBuilder( functionName )
				.setArgumentsValidator( StandardArgumentsValidators.composite(
						StandardArgumentsValidators.exactly( 2 ),
						QdrantVectorArgumentValidator.INSTANCE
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
		// The name of a collection is used as directory name
		return 255;
	}

	@Override
	protected String columnType(int sqlTypeCode) {
		// Qdrant is schemaless, so these names are only used to describe the type of a value
		return switch ( sqlTypeCode ) {
			case REAL -> "float";
			case FLOAT, DOUBLE, SqlTypes.NUMERIC, DECIMAL -> "double";
			case CHAR, VARCHAR, NCHAR, NVARCHAR, CLOB, NCLOB -> "varchar";
			// Temporal values are stored as ISO-8601 strings
			case DATE, TIME, TIMESTAMP, TIMESTAMP_UTC, TIME_WITH_TIMEZONE, TIMESTAMP_WITH_TIMEZONE -> "varchar";
			// Qdrant has no binary types, so binary data is stored as hex coded string
			case BINARY, VARBINARY, BLOB -> "varchar";
			default -> super.columnType( sqlTypeCode );
		};
	}

	@Override
	public String getArrayTypeName(String javaElementTypeName, String elementTypeName, Integer maxLength) {
		return elementTypeName + " array";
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
		throw new UnsupportedOperationException( "Qdrant does not support binary literals" );
	}

	@Override
	public void appendUUIDLiteral(SqlAppender appender, UUID literal) {
		appendLiteral( appender, literal.toString() );
	}

	@Override
	public Exporter<Table> getTableExporter() {
		return QdrantTableExporter.INSTANCE;
	}

	@Override
	public Exporter<Index> getIndexExporter() {
		return QdrantIndexExporter.INSTANCE;
	}

	@Override
	public Exporter<ForeignKey> getForeignKeyExporter() {
		return QdrantForeignKeyExporter.INSTANCE;
	}

	@Override
	public GenerationType getNativeValueGenerationStrategy() {
		// Qdrant can't generate ids, so there is no native strategy. Only assigned ids are supported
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
				.map( tableName -> QdrantJsonHelper.serializeDefinition( new QdrantTruncateCollection( tableName ) ) )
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
		return new QdrantSqlAstTranslator<>(
				new SqlAstTranslationRequest.ModelMutation<>( request.sessionFactory(), optionalTableUpdate )
		).createUpsertOperation( optionalTableUpdate );
	}

	@Override
	public SqlAstTranslatorFactory getSqlAstTranslatorFactory() {
		return new StandardSqlAstTranslatorFactory() {
			@Override
			protected <S extends Statement, O extends JdbcOperation> SqlAstTranslator<O> createTranslator(
					SqlAstTranslationRequest<S, O> request) {
				return new QdrantSqlAstTranslator<>( request );
			}
		};
	}
}
