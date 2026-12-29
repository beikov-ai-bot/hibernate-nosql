/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone;

import com.google.gson.JsonPrimitive;
import jakarta.persistence.GenerationType;
import org.hibernate.LockOptions;
import org.hibernate.annotations.OnDeleteAction;
import org.hibernate.boot.model.FunctionContributions;
import org.hibernate.boot.model.TypeContributions;
import org.hibernate.cfg.FetchSettings;
import org.hibernate.pinecone.internal.PineconeArrayContainsFunction;
import org.hibernate.pinecone.internal.PineconeArrayIncludesFunction;
import org.hibernate.pinecone.internal.PineconeArrayIntersectsFunction;
import org.hibernate.pinecone.internal.PineconeArrayJdbcType;
import org.hibernate.pinecone.internal.PineconeFloat32VectorJdbcType;
import org.hibernate.pinecone.internal.PineconeSparseFloatVectorJdbcType;
import org.hibernate.pinecone.internal.PineconeTextMatchFunction;
import org.hibernate.pinecone.internal.PineconeForeignKeyExporter;
import org.hibernate.pinecone.internal.PineconeIndexExporter;
import org.hibernate.pinecone.internal.PineconeSqlAstTranslator;
import org.hibernate.pinecone.internal.PineconeTableExporter;
import org.hibernate.pinecone.internal.TimeUtcAsJdbcTimeJdbcType;
import org.hibernate.pinecone.internal.UuidAsVarcharJdbcType;
import org.hibernate.pinecone.jdbc.PineconeJsonHelper;
import org.hibernate.pinecone.jdbc.PineconeStatementDefinition;
import org.hibernate.pinecone.jdbc.PineconeTruncateIndex;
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
import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.config.spi.StandardConverters;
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
 * A dialect for the Pinecone vector store.
 * <p>
 * Pinecone is schemaless and has no query language, so the "SQL" this dialect produces is the JSON serialized form
 * of a {@link PineconeStatementDefinition}.
 */
public class PineconeDialect extends Dialect {

	// The version of the Pinecone API, which has the form YYYY-MM
	private static final Pattern VERSION_PATTERN = Pattern.compile( "(\\d{4})-(\\d{2})" );
	// The API version of Pinecone Local, which is the oldest version that the driver is tested with
	private static final DatabaseVersion MINIMUM_VERSION = DatabaseVersion.make( 2025, 1 );

	private boolean addMissingVectorField;

	@SuppressWarnings("unused")
	public PineconeDialect() {
		this( MINIMUM_VERSION );
	}

	public PineconeDialect(DialectResolutionInfo info) {
		this( determineVersion( info ) );
	}

	public PineconeDialect(DatabaseVersion version) {
		super( version );
	}

	/**
	 * @see PineconeSettings#ADD_MISSING_VECTOR_FIELD
	 */
	public boolean isAddMissingVectorField() {
		return addMissingVectorField;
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

	/**
	 * Parses the version of the Pinecone API, which the driver reports as version of the database,
	 * e.g. <code>2026-10</code>. The year is the major version and the month is the minor version.
	 */
	public static DatabaseVersion parseVersion(String versionString) {
		final Matcher matcher = VERSION_PATTERN.matcher( versionString == null ? "" : versionString );
		if ( matcher.matches() ) {
			return new SimpleDatabaseVersion( parseInt( matcher.group( 1 ) ), parseInt( matcher.group( 2 ) ) );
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
		addMissingVectorField = serviceRegistry.getService( ConfigurationService.class )
				.getSetting( PineconeSettings.ADD_MISSING_VECTOR_FIELD, StandardConverters.BOOLEAN, false );

		final TypeConfiguration typeConfiguration = typeContributions.getTypeConfiguration();
		final JavaTypeRegistry javaTypeRegistry = typeConfiguration.getJavaTypeRegistry();
		final JdbcTypeRegistry jdbcTypeRegistry = typeConfiguration.getJdbcTypeRegistry();
		final DdlTypeRegistry ddlTypeRegistry = typeConfiguration.getDdlTypeRegistry();
		final BasicTypeRegistry basicTypeRegistry = typeConfiguration.getBasicTypeRegistry();

		typeContributions.contributeJdbcType( UuidAsVarcharJdbcType.INSTANCE );

		// Pinecone only supports dense 32-bit float vectors, so no other dense vector type is registered
		final ArrayJdbcType genericVectorJdbcType = new PineconeFloat32VectorJdbcType(
				jdbcTypeRegistry.getDescriptor( FLOAT ),
				VECTOR
		);
		typeContributions.contributeJdbcType( genericVectorJdbcType );
		final ArrayJdbcType floatVectorJdbcType = new PineconeFloat32VectorJdbcType(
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

		// A sparse vector, which only the Documents API of Pinecone supports
		jdbcTypeRegistry.addTypeConstructor( PineconeSparseFloatVectorJdbcType.Constructor.INSTANCE );
		javaTypeRegistry.addDescriptor( SparseFloatVectorJavaType.INSTANCE );
		ddlTypeRegistry.addDescriptor( new DdlTypeImpl( SqlTypes.SPARSE_VECTOR_FLOAT32, "sparse_float_vector", this ) );

		jdbcTypeRegistry.addDescriptor( TimeUtcAsJdbcTimeJdbcType.INSTANCE );

		// Since binary data is represented as hex coded string, it has to be properly handled when reading from JDBC
		jdbcTypeRegistry.addTypeConstructor( PineconeArrayJdbcType.PineconeArrayJdbcTypeConstructor.INSTANCE );
	}

	@Override
	public void initializeFunctionRegistry(FunctionContributions functionContributions) {
		super.initializeFunctionRegistry( functionContributions );
		final TypeConfiguration typeConfiguration = functionContributions.getTypeConfiguration();
		final BasicTypeRegistry basicTypeRegistry = typeConfiguration.getBasicTypeRegistry();
		final SqmFunctionRegistry functionRegistry = functionContributions.getFunctionRegistry();
		final BasicType<Double> doubleType = basicTypeRegistry.resolve( StandardBasicTypes.DOUBLE );
		// The distance functions that match the distance metrics that Pinecone supports
		registerVectorDistanceFunction( functionRegistry, "cosine_distance", doubleType );
		registerVectorDistanceFunction( functionRegistry, "euclidean_distance", doubleType );
		registerVectorDistanceFunction( functionRegistry, "euclidean_squared_distance", doubleType );
		functionRegistry.registerAlternateKey( "l2_distance", "euclidean_distance" );
		registerVectorDistanceFunction( functionRegistry, "negative_inner_product", doubleType );
		registerVectorDistanceFunction( functionRegistry, "inner_product", doubleType );


		functionRegistry.register( "array", new ArrayConstructorFunction( false, false ) );
		functionRegistry.register( "array_list", new ArrayConstructorFunction( true, false ) );
		functionRegistry.register( "array_contains", new PineconeArrayContainsFunction( typeConfiguration ) );
		functionRegistry.register( "array_contains_nullable", new PineconeArrayContainsFunction( typeConfiguration ) );
		functionRegistry.register( "array_includes", new PineconeArrayIncludesFunction( typeConfiguration ) );
		functionRegistry.register( "array_includes_nullable", new PineconeArrayIncludesFunction( typeConfiguration ) );
		functionRegistry.register( "array_intersects", new PineconeArrayIntersectsFunction( typeConfiguration ) );
		functionRegistry.register( "array_intersects_nullable", new PineconeArrayIntersectsFunction( typeConfiguration ) );

		// The text-match operators of the Documents API
		for ( String name : List.of(
				PineconeTextMatchFunction.MATCH_PHRASE,
				PineconeTextMatchFunction.MATCH_ALL,
				PineconeTextMatchFunction.MATCH_ANY ) ) {
			functionRegistry.register( name, new PineconeTextMatchFunction( name, typeConfiguration ) );
		}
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
		return 512;
	}

	@Override
	protected String columnType(int sqlTypeCode) {
		// Pinecone is schemaless, so these names are only used to describe the type of a value
		return switch ( sqlTypeCode ) {
			case REAL -> "float";
			case FLOAT, DOUBLE, SqlTypes.NUMERIC, DECIMAL -> "double";
			case CHAR, VARCHAR, NCHAR, NVARCHAR, CLOB, NCLOB -> "varchar";
			// Temporal values are stored as milliseconds since the epoch
			case DATE, TIME, TIMESTAMP, TIMESTAMP_UTC, TIME_WITH_TIMEZONE, TIMESTAMP_WITH_TIMEZONE -> "double";
			// Pinecone has no binary types, so binary data is stored as hex coded string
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
		throw new UnsupportedOperationException( "Pinecone does not support binary literals" );
	}

	@Override
	public void appendUUIDLiteral(SqlAppender appender, UUID literal) {
		appendLiteral( appender, literal.toString() );
	}

	@Override
	public Exporter<Table> getTableExporter() {
		return PineconeTableExporter.INSTANCE;
	}

	@Override
	public Exporter<Index> getIndexExporter() {
		return PineconeIndexExporter.INSTANCE;
	}

	@Override
	public Exporter<ForeignKey> getForeignKeyExporter() {
		return PineconeForeignKeyExporter.INSTANCE;
	}

	@Override
	public GenerationType getNativeValueGenerationStrategy() {
		// Pinecone can't generate ids, so there is no native strategy. Only assigned ids are supported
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
				.map( tableName -> PineconeJsonHelper.serializeDefinition( new PineconeTruncateIndex( tableName ) ) )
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
		return new PineconeSqlAstTranslator<>(
				new SqlAstTranslationRequest.ModelMutation<>( request.sessionFactory(), optionalTableUpdate )
		).createUpsertOperation( optionalTableUpdate );
	}

	@Override
	public SqlAstTranslatorFactory getSqlAstTranslatorFactory() {
		return new StandardSqlAstTranslatorFactory() {
			@Override
			protected <S extends Statement, O extends JdbcOperation> SqlAstTranslator<O> createTranslator(
					SqlAstTranslationRequest<S, O> request) {
				return new PineconeSqlAstTranslator<>( request );
			}
		};
	}
}
