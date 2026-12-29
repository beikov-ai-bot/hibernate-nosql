/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.hibernate.Locking;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.pinecone.PineconeDialect;
import org.hibernate.pinecone.jdbc.PineconeJsonHelper;
import org.hibernate.pinecone.jdbc.PineconeArrayValue;
import org.hibernate.pinecone.jdbc.PineconeBooleanValue;
import org.hibernate.pinecone.jdbc.PineconeNullValue;
import org.hibernate.pinecone.jdbc.PineconeNumberValue;
import org.hibernate.pinecone.jdbc.PineconeOperator;
import org.hibernate.pinecone.jdbc.PineconeParameterValue;
import org.hibernate.pinecone.jdbc.PineconeStringValue;
import org.hibernate.pinecone.jdbc.PineconeValue;
import org.hibernate.pinecone.jdbc.AbstractPineconeDataStatement;
import org.hibernate.pinecone.jdbc.AbstractPineconeFilterableStatement;
import org.hibernate.pinecone.jdbc.AbstractPineconeQuery;
import org.hibernate.pinecone.jdbc.PineconeAdd;
import org.hibernate.pinecone.jdbc.PineconeDelete;
import org.hibernate.pinecone.jdbc.PineconeGet;
import org.hibernate.pinecone.jdbc.PineconeQuery;
import org.hibernate.pinecone.jdbc.PineconeRecordsStatement;
import org.hibernate.pinecone.jdbc.PineconeUpdate;
import org.hibernate.pinecone.jdbc.PineconeUpsert;
import org.hibernate.pinecone.jdbc.PineconeStatementDefinition;
import org.hibernate.dialect.sql.ast.spi.AbstractSqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.ReturningRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.ReturningRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.SetReturningFunctionRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import org.hibernate.internal.util.QuotingHelper;
import org.hibernate.metamodel.mapping.DiscriminatorMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.sql.spi.mutation.jdbc.UpsertOperation;
import org.hibernate.sql.spi.mutation.jdbc.DeleteOrUpsertOperation;
import org.hibernate.sql.spi.mutation.MutationOperation;
import org.hibernate.jdbc.Expectation;
import org.hibernate.sql.ast.spi.model.ColumnValueBinding;
import org.hibernate.sql.ast.spi.model.AbstractRestrictedTableMutation;
import org.hibernate.metamodel.mapping.internal.EntityCollectionPart;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.ModelPartContainer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.query.SortDirection;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.query.sqm.tree.spi.expression.Conversion;
import org.hibernate.sql.ast.spi.Statement;
import org.hibernate.sql.ast.spi.model.AbstractTableMutation;
import org.hibernate.sql.ast.spi.model.ColumnWriteFragment;
import org.hibernate.sql.ast.spi.model.OptionalTableUpdate;
import org.hibernate.sql.ast.spi.model.TableDeleteCustomSql;
import org.hibernate.sql.ast.spi.model.TableDeleteStandard;
import org.hibernate.sql.ast.spi.model.TableInsertCustomSql;
import org.hibernate.sql.ast.spi.model.TableInsertStandard;
import org.hibernate.sql.ast.spi.model.TableUpdateCustomSql;
import org.hibernate.sql.ast.spi.model.TableUpdateStandard;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.query.delete.DeleteStatement;
import org.hibernate.sql.ast.spi.query.expression.*;
import org.hibernate.sql.ast.spi.query.from.FromClause;
import org.hibernate.sql.ast.spi.query.from.NamedTableReference;
import org.hibernate.sql.ast.spi.query.from.TableGroup;
import org.hibernate.sql.ast.spi.query.insert.InsertSelectStatement;
import org.hibernate.sql.ast.spi.query.insert.Values;
import org.hibernate.sql.ast.spi.query.predicate.BetweenPredicate;
import org.hibernate.sql.ast.spi.query.predicate.BooleanExpressionPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ComparisonPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ExistsPredicate;
import org.hibernate.sql.ast.spi.query.predicate.FilterPredicate;
import org.hibernate.sql.ast.spi.query.predicate.GroupedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InArrayPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.LikePredicate;
import org.hibernate.sql.ast.spi.query.predicate.NegatedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.SqlFragmentPredicate;
import org.hibernate.sql.ast.spi.query.predicate.ThruthnessPredicate;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.sql.exec.ExecutionException;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.exec.spi.JdbcParameterBinding;
import org.hibernate.sql.model.LegacyMutationTarget;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.HashSet;
import java.util.Set;
import java.util.function.Consumer;

import static org.hibernate.pinecone.jdbc.PineconeJsonHelper.DISTANCE_FIELD_PREFIX;

/**
 * Translates SQL AST to a {@link PineconeStatementDefinition}.
 * <p>
 * Predicates are rendered as JSON text of the Pinecone <code>where</code> filter into the SQL buffer,
 * which is then parsed. Since Pinecone has no negation operator, negations are pushed down to the operators.
 */
public class PineconeSqlAstTranslator<T extends JdbcOperation> extends AbstractSqlAstTranslator<T> {

	/**
	 * Rendered instead of a predicate that was applied in a different way e.g. a vector distance restriction.
	 */
	private static final String TRUE_CONSTANT = "true";
	// The key of a filter that matches no record
	private static final String UNKNOWN_KEY = "#unknown";

	private AbstractPineconeDataStatement pineconeStatement;

	private AbstractPineconeQuery query() {
		if ( pineconeStatement instanceof AbstractPineconeQuery query ) {
			return query;
		}
		throw new UnsupportedOperationException( "Pinecone only supports this for select queries" );
	}

	private AbstractPineconeFilterableStatement filterable() {
		if ( pineconeStatement instanceof AbstractPineconeFilterableStatement filterable ) {
			return filterable;
		}
		throw new UnsupportedOperationException( "Pinecone does not support restrictions for this statement" );
	}

	private PineconeRecordsStatement records() {
		return (PineconeRecordsStatement) pineconeStatement;
	}
	private boolean negated;
	// The metric of the distance functions of the vector search of the statement
	private String vectorSearchSpace;
	private int lastParameterPosition;

	public PineconeSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	/**
	 * The base translator reads the final statement from its SQL buffer,
	 * so the JSON representation of the Pinecone statement is written to it once the statement was built.
	 */
	/**
	 * The driver refers to the id and the vector of a record through reserved names.
	 * The fields need no labels, since a result is read by position.
	 */
	private void useReservedNames() {
		if ( pineconeStatement instanceof AbstractPineconeQuery query && query.getFields() != null ) {
			final Map<String, String> fields = new LinkedHashMap<>();
			for ( String column : query.getFields().keySet() ) {
				fields.put( reservedName( column ), "" );
			}
			query.setFields( fields );
		}
		if ( pineconeStatement instanceof PineconeRecordsStatement recordsStatement && recordsStatement.getRecords() != null ) {
			for ( Map<String, PineconeValue> record : recordsStatement.getRecords() ) {
				final Map<String, PineconeValue> copy = new LinkedHashMap<>( record );
				record.clear();
				copy.forEach( (column, value) -> record.put( reservedName( column ), value ) );
			}
		}
	}

	private String reservedName(String column) {
		if ( column.equals( idColumn ) ) {
			return PineconeJsonHelper.ID_KEY;
		}
		else if ( column.equals( embeddingColumn() ) ) {
			return PineconeJsonHelper.EMBEDDING_KEY;
		}
		else if ( column.equals( sparseColumn() ) ) {
			return PineconeJsonHelper.SPARSE_EMBEDDING_KEY;
		}
		return column;
	}

	private void finishStatement() {
		rejectNullsForNonNullableColumns();
		useReservedNames();
		// The statement refers to the table up to here, since that is what the columns are determined for
		final PineconeIndexMetrics indexMetrics =
				getSessionFactory().getServiceRegistry().getService( PineconeIndexMetrics.class );
		if ( indexMetrics != null ) {
			pineconeStatement.setIndex( indexMetrics.getIndexName( pineconeStatement.getIndex() ) );
		}
		pineconeStatement.setParameterCount( getParameterBinders().size() );
		final StringBuilder buffer = getSqlBuffer();
		buffer.setLength( 0 );
		buffer.append( PineconeJsonHelper.serializeDefinition( (PineconeStatementDefinition) pineconeStatement ) );
	}

	@Override
	protected ReturningRenderingSupport getReturningRenderingSupport() {
		return request -> request.returningColumns().isEmpty()
				? new ReturningRenderingPlan.None()
				: new ReturningRenderingPlan.Clause();
	}

	@Override
	protected void renderReturningClause(List<ColumnReference> returningColumns) {
		if ( !returningColumns.isEmpty() ) {
			throw new UnsupportedOperationException( "Returning columns are not supported by Pinecone" );
		}
	}

	@Override
	protected SetReturningFunctionRenderingSupport getSetReturningFunctionRenderingSupport() {
		return request -> {
			throw new UnsupportedOperationException( "Set-returning functions are not supported by Pinecone" );
		};
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Statements

	@Override
	protected void renderSelectStatement(SelectStatement statement) {
		if ( !statement.getCteStatements().isEmpty() ) {
			throw new UnsupportedOperationException( "CTEs are not supported by Pinecone" );
		}
		pineconeStatement = new PineconeGet();
		super.renderSelectStatement( statement );
		finishStatement();
	}

	@Override
	protected void renderDeleteStatementOnly(DeleteStatement statement) {
		pineconeStatement = new PineconeDelete();
		renderDeleteClause( statement );
		if ( hasNonTrivialFromClause( statement.getFromClause() ) ) {
			throw new UnsupportedOperationException( "Joins in deletes are not supported by Pinecone" );
		}
		idColumn = getPrimaryKey().getSelectionExpression();
		applyRestriction( statement.getRestriction() );
		if ( !statement.getReturningColumns().isEmpty() ) {
			throw new UnsupportedOperationException( "Returning columns in deletes are not supported by Pinecone" );
		}
		finishStatement();
	}

	@Override
	protected void renderDeleteClause(DeleteStatement statement) {
		withClause( Clause.DELETE, () -> renderDmlTargetTableExpression( statement.getTargetTable() ) );
	}

	@Override
	protected void renderUpdateStatementOnly(UpdateStatement statement) {
		pineconeStatement = new PineconeUpdate();
		renderUpdateClause( statement );
		if ( hasNonTrivialFromClause( statement.getFromClause() ) ) {
			throw new UnsupportedOperationException( "Joins in updates are not supported by Pinecone" );
		}
		idColumn = getPrimaryKey().getSelectionExpression();
		final Map<String, PineconeValue> record = records().addRecord();
		withClause( Clause.SET, () -> {
			for ( Assignment assignment : statement.getAssignments() ) {
				final List<ColumnReference> columnReferences = assignment.getAssignable().getColumnReferences();
				if ( columnReferences.size() != 1 ) {
					throw new UnsupportedOperationException( "Pinecone only supports assignments of single columns" );
				}
				final String column = columnReferences.get( 0 ).getColumnExpression();
				if ( column.equals( idColumn ) ) {
					throw new UnsupportedOperationException( "Pinecone does not support updating the id of a record" );
				}
				record.put( column, renderValue( assignment.getAssignedValue() ) );
			}
		} );
		applyRestriction( statement.getRestriction() );
		if ( !statement.getReturningColumns().isEmpty() ) {
			throw new UnsupportedOperationException( "Returning columns in updates are not supported by Pinecone" );
		}
		finishStatement();
	}

	@Override
	protected void renderUpdateClause(UpdateStatement updateStatement) {
		withClause( Clause.UPDATE, () -> renderDmlTargetTableExpression( updateStatement.getTargetTable() ) );
	}

	@Override
	protected void renderAssignment(Assignment assignment) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderInsertStatement(InsertSelectStatement statement, InsertConflictRenderingPlan conflictPlan) {
		if ( statement.getConflictClause() != null ) {
			throw new UnsupportedOperationException( "Conflict clauses are not supported by Pinecone" );
		}
		if ( statement.getSourceSelectStatement() != null ) {
			throw new UnsupportedOperationException( "Insert-select statements are not supported by Pinecone" );
		}
		withClause( Clause.INSERT, () -> {
			pineconeStatement = new PineconeAdd();
			final LegacyMutationTarget<?> mutationTarget = (LegacyMutationTarget<?>) statement.getMutationTarget();
			pineconeStatement.setIndex( mutationTarget.getIdentifierTableName() );
			idColumn = getPrimaryKey().getSelectionExpression();
			registerAffectedTable( statement.getTargetTable() );

			withClause( Clause.VALUES, () -> {
				final List<ColumnReference> targetColumns = statement.getTargetColumns();
				for ( Values values : statement.getValuesList() ) {
					final Map<String, PineconeValue> record = records().addRecord();
					final List<Expression> expressions = values.getExpressions();
					for ( int i = 0; i < expressions.size(); i++ ) {
						record.put( targetColumns.get( i ).getColumnExpression(), renderValue( expressions.get( i ) ) );
					}
					addDefaultEmbeddingIfNeeded( record, mutationTarget.getTargetPart() );
				}
			} );
		} );
		finishStatement();
	}

	private void addDefaultEmbeddingIfNeeded(Map<String, PineconeValue> record, ModelPartContainer targetPart) {
		if ( !record.containsKey( embeddingColumn() )
				&& ( (PineconeDialect) getDialect() ).isAddMissingVectorField()
				&& !hasVector( targetPart ) ) {
			record.put( embeddingColumn(), new PineconeArrayValue( new PineconeNumberValue( 1 ), new PineconeNumberValue( 0 ) ) );
		}
	}

	private boolean hasVector(ModelPartContainer modelPartContainer) {
		if ( modelPartContainer instanceof EntityMappingType entityMappingType ) {
			final var attributeMappings = entityMappingType.getAttributeMappings();
			final var attributeCount = entityMappingType.getNumberOfAttributeMappings();
			for ( int i = 0; i < attributeCount; i++ ) {
				if ( hasVector( (JdbcMappingContainer) attributeMappings.get( i ) ) ) {
					return true;
				}
			}
			return false;
		}
		else {
			return hasVector( (JdbcMappingContainer) modelPartContainer );
		}
	}

	private boolean hasVector(JdbcMappingContainer modelPartContainer) {
		final int jdbcTypeCount = modelPartContainer.getJdbcTypeCount();
		for ( int i = 0; i < jdbcTypeCount; i++ ) {
			if ( isVector( modelPartContainer.getJdbcMapping( i ).getJdbcType().getDdlTypeCode() ) ) {
				return true;
			}
		}
		return false;
	}

	/**
	 * The columns of an index that need special treatment.
	 *
	 * @param embeddingColumn The dense vector column, which is mapped to the vector of a Pinecone record
	 * @param sparseColumn The sparse vector column, which is mapped to the sparse vector of a Pinecone document, if any
	 * @param columns All known columns
	 * @param nullableColumns The columns that can be null
		 * @param booleanColumns The columns that hold a boolean
	 */
	private record IndexColumns(
			String embeddingColumn,
			String sparseColumn,
			Set<String> columns,
			Set<String> nullableColumns,
			Set<String> booleanColumns) {
	}

	private IndexColumns indexColumns;
	private String idColumn;
	private String indexColumnsOwner;

	/**
	 * Determines the columns of the index of the current statement from the entities that are mapped to it.
	 */
	private IndexColumns indexColumns() {
		final String index = pineconeStatement.getIndex();
		if ( indexColumns != null && Objects.equals( index, indexColumnsOwner ) ) {
			return indexColumns;
		}
		final Set<String> columns = new HashSet<>();
		final Set<String> nullableColumns = new HashSet<>();
		final Set<String> booleanColumns = new HashSet<>();
		final String[] specialColumns = new String[2];
		final SelectableConsumer consumer = (selectableIndex, selectable) -> {
			if ( selectable.isFormula() || !selectable.getContainingTableExpression().equals( index ) ) {
				return;
			}
			final String column = selectable.getSelectionExpression();
			columns.add( column );
			if ( selectable.isNullable() ) {
				nullableColumns.add( column );
			}
			final int typeCode = selectable.getJdbcMapping().getJdbcType().getDdlTypeCode();
			if ( typeCode == SqlTypes.BOOLEAN || typeCode == SqlTypes.BIT ) {
				booleanColumns.add( column );
			}
			if ( isSparseVector( typeCode ) ) {
				specialColumns[1] = column;
			}
			else if ( isVector( typeCode ) ) {
				specialColumns[0] = column;
			}
		};
		if ( index != null ) {
			getSessionFactory().getMappingMetamodel().forEachEntityDescriptor( entityDescriptor -> {
				entityDescriptor.getIdentifierMapping().forEachSelectable( consumer );
				entityDescriptor.forEachSelectable( consumer );
			} );
		}
		// Without such a column, use the reserved name, which no column can have
		final String embeddingColumn = specialColumns[0] != null ? specialColumns[0] : PineconeJsonHelper.EMBEDDING_KEY;
		indexColumnsOwner = index;
		indexColumns = new IndexColumns(
				embeddingColumn,
				specialColumns[1],
				columns,
				nullableColumns,
				booleanColumns
		);
		return indexColumns;
	}

	public static boolean isSparseVector(int jdbcTypeCode) {
		return switch ( jdbcTypeCode ) {
			case SqlTypes.SPARSE_VECTOR_INT8, SqlTypes.SPARSE_VECTOR_FLOAT32, SqlTypes.SPARSE_VECTOR_FLOAT64 -> true;
			default -> false;
		};
	}

	public static boolean isVector(int jdbcTypeCode) {
		return switch ( jdbcTypeCode ) {
			case SqlTypes.VECTOR, SqlTypes.VECTOR_BINARY, SqlTypes.VECTOR_INT8, SqlTypes.VECTOR_FLOAT16,
				SqlTypes.VECTOR_FLOAT32, SqlTypes.VECTOR_FLOAT64, SqlTypes.SPARSE_VECTOR_INT8,
				SqlTypes.SPARSE_VECTOR_FLOAT32, SqlTypes.SPARSE_VECTOR_FLOAT64 -> true;
			default -> false;
		};
	}

	@Override
	protected void renderQueryGroup(QueryGroup queryGroup) {
		throw new UnsupportedOperationException( "Set operations are not supported by Pinecone" );
	}

	@Override
	protected void renderQueryClauses(QuerySpec querySpec) {
		final Predicate havingClauseRestrictions = querySpec.getHavingClauseRestrictions();
		if ( havingClauseRestrictions != null && !havingClauseRestrictions.isEmpty() ) {
			throw new UnsupportedOperationException( "Having clause is not supported by Pinecone" );
		}
		final List<Expression> groupByClauseExpressions = querySpec.getGroupByClauseExpressions();
		if ( groupByClauseExpressions != null && !groupByClauseExpressions.isEmpty() ) {
			throw new UnsupportedOperationException( "Group by clause is not supported by Pinecone" );
		}
		renderPineconeFromClause( querySpec.getFromClause() );
		idColumn = getPrimaryKey().getSelectionExpression();

		final List<SortSpecification> sortSpecifications = querySpec.getSortSpecifications();
		if ( sortSpecifications != null && !sortSpecifications.isEmpty() ) {
			final SortSpecification sortSpecification = sortSpecifications.get( 0 );
			final Expression sortExpression = resolveAliasedExpression( sortSpecification.getSortExpression() );
			final DistanceFunctionKind kind;
			if ( sortSpecifications.size() == 1
					&& sortExpression instanceof FunctionExpression sortFunction
					&& ( kind = DistanceFunctionKind.of( sortFunction ) ) != null ) {
				final SortDirection sortOrder = sortSpecification.getSortOrder() == null
						? SortDirection.ASCENDING
						: sortSpecification.getSortOrder();
				if ( kind.getDefaultOrder() != sortOrder ) {
					throw new UnsupportedOperationException(
							"Pinecone only supports ordering by vector distance in the natural order. For "
									+ kind.functionName + " " + kind.getDefaultOrder() + " is expected but got " + sortOrder );
				}
				addVectorSearch( kind, sortFunction );
			}
			else {
				throw new UnsupportedOperationException( "Pinecone only supports ordering by vector distance" );
			}
		}

		visitSelectClause( querySpec.getSelectClause() );
		applyRestriction( querySpec.getWhereClauseRestrictions() );
		visitOffsetFetchClause( querySpec );
		// The locking clause is rendered by the base translator after the query clauses
	}

	private void renderPineconeFromClause(FromClause fromClause) {
		if ( fromClause == null || fromClause.getRoots().isEmpty() ) {
			throw new UnsupportedOperationException( "Pinecone doesn't support an empty from clause" );
		}
		if ( fromClause.getRoots().size() > 1 ) {
			throw new UnsupportedOperationException( "Pinecone doesn't support multiple from clause items" );
		}
		final TableGroup root = fromClause.getRoots().get( 0 );
		if ( root.hasRealJoins() ) {
			throw new UnsupportedOperationException( "Pinecone doesn't support joins" );
		}
		if ( !( root.getPrimaryTableReference() instanceof NamedTableReference tableReference ) ) {
			throw new UnsupportedOperationException( "Pinecone only supports named table references" );
		}
		pineconeStatement.setIndex( tableReference.getTableId() );
		registerAffectedTable( tableReference );
	}

	@Override
	protected void renderDmlTargetTableExpression(NamedTableReference tableReference) {
		pineconeStatement.setIndex( tableReference.getTableId() );
		registerAffectedTable( tableReference );
	}

	@Override
	protected String determineColumnReferenceQualifier(ColumnReference columnReference) {
		// no aliases exist, so no qualifier
		return null;
	}

	@Override
	protected LockStrategy determineLockingStrategy(QuerySpec querySpec, Locking.FollowOn followOnStrategy) {
		// Force the locking clause so we can error out early
		return LockStrategy.CLAUSE;
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Select clause, offset and fetch

	@Override
	protected void renderSelectClause(SelectClause selectClause) {
		if ( selectClause.isDistinct() ) {
			throw new UnsupportedOperationException( "Distinct clause is not supported by Pinecone" );
		}
		renderSelectItems( selectClause );
		renderVirtualSelections( selectClause );
		// Clear out the commas
		getSqlBuffer().setLength( 0 );
	}

	@Override
	protected void renderSelectExpression(Expression expression) {
		// Clear out the commas
		getSqlBuffer().setLength( 0 );

		final ColumnReference columnReference = expression.getColumnReference();
		final DistanceFunctionKind kind;
		if ( query().isCount() ) {
			throw new UnsupportedOperationException( "Pinecone only supports count(*) as only item in the SELECT clause" );
		}
		else if ( columnReference != null ) {
			query().addField( columnReference.getColumnExpression() );
		}
		else if ( expression instanceof FunctionExpression functionExpression
				&& ( kind = DistanceFunctionKind.of( functionExpression ) ) != null ) {
			query().addField( DISTANCE_FIELD_PREFIX + kind.functionName );
			addVectorSearch( kind, functionExpression );
		}
		else if ( expression instanceof FunctionExpression functionExpression
				&& "count".equals( functionExpression.getFunctionName() )
				&& functionExpression.getArguments().size() == 1
				&& functionExpression.getArguments().get( 0 ) instanceof Star
				&& query().getFields() == null ) {
			query().setCount( true );
		}
		else {
			throw new UnsupportedOperationException(
					"Only column references, vector distance functions and count(*) are supported by Pinecone in the SELECT clause" );
		}
	}

	@Override
	protected void renderOffset(Expression offsetExpression, boolean renderOffsetRowsKeyword) {
		withClause( Clause.OFFSET, () -> renderOffsetExpression( offsetExpression ) );
	}

	@Override
	protected void renderFetch(Expression fetchExpression, Expression offsetExpressionToAdd, FetchClauseType fetchClauseType) {
		if ( fetchClauseType != null && fetchClauseType != FetchClauseType.ROWS_ONLY ) {
			throw new UnsupportedOperationException( "Fetch clause " + fetchClauseType + " is not supported by Pinecone" );
		}
		withClause( Clause.FETCH, () -> renderFetchExpression( fetchExpression ) );
	}

	@Override
	protected void renderOffsetExpression(Expression offsetExpression) {
		final Number offset = getLiteralValue( offsetExpression );
		query().setOffset( offset.longValue() );
	}

	@Override
	protected void renderFetchExpression(Expression fetchExpression) {
		final Number limit = getLiteralValue( fetchExpression );
		query().setLimit( limit.longValue() );
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Vector search

	enum DistanceFunctionKind {
		COSINE( "cosine_distance", "cosine" ),
		EUCLIDEAN( "euclidean_distance", "l2" ),
		EUCLIDEAN_SQUARED( "euclidean_squared_distance", "l2" ),
		INNER_PRODUCT( "inner_product", "ip" ),
		NEGATIVE_INNER_PRODUCT( "negative_inner_product", "ip" );

		final String functionName;
		final String space;

		DistanceFunctionKind(String functionName, String space) {
			this.functionName = functionName;
			this.space = space;
		}

		static DistanceFunctionKind of(FunctionExpression functionExpression) {
			for ( DistanceFunctionKind kind : values() ) {
				if ( kind.functionName.equals( functionExpression.getFunctionName() ) ) {
					return kind;
				}
			}
			return null;
		}

		SortDirection getDefaultOrder() {
			// Pinecone returns the nearest neighbors first, which have the highest inner product
			return this == INNER_PRODUCT ? SortDirection.DESCENDING : SortDirection.ASCENDING;
		}
	}

	private void addVectorSearch(DistanceFunctionKind kind, FunctionExpression functionExpression) {
		final ColumnReference vectorColumn;
		if ( !( functionExpression.getArguments().get( 0 ) instanceof Expression vectorExpression )
				|| ( vectorColumn = vectorExpression.getColumnReference() ) == null ) {
			throw new UnsupportedOperationException( "Vector search only works on a column in Pinecone" );
		}
		final boolean sparse = vectorColumn.getColumnExpression().equals( sparseColumn() );
		if ( !sparse && !embeddingColumn().equals( vectorColumn.getColumnExpression() ) ) {
			throw new UnsupportedOperationException(
					"Vector search only works on the [" + embeddingColumn() + "] column in Pinecone, but got: "
							+ vectorColumn.getColumnExpression() );
		}
		if ( sparse && !"ip".equals( kind.space ) ) {
			throw new UnsupportedOperationException( "The distance function [" + kind.functionName
					+ "] is not supported for the sparse vector column [" + sparseColumn()
					+ "], since Pinecone only supports the inner product for sparse vectors" );
		}
		if ( !( pineconeStatement instanceof AbstractPineconeQuery ) ) {
			throw new UnsupportedOperationException( "Vector search only works for select queries in Pinecone" );
		}
		// Pinecone computes distances with the metric that the index was created with, so a function that expects
		// a different metric would silently produce wrong distances. The driver does not check that
		final PineconeIndexMetrics indexMetrics =
				getSessionFactory().getServiceRegistry().getService( PineconeIndexMetrics.class );
		// The metric only applies to the dense vector
		final String space = indexMetrics == null || sparse
				? null
				: indexMetrics.getMetric( pineconeStatement.getIndex() );
		if ( space != null && !space.equals( kind.space ) ) {
			throw new UnsupportedOperationException( "The distance function [" + kind.functionName
					+ "] requires the metric [" + kind.space + "], but the table ["
					+ pineconeStatement.getIndex() + "] uses the metric [" + space + "]" );
		}
		final Expression vectorParameter = (Expression) functionExpression.getArguments().get( 1 );
		if ( !isParameter( vectorParameter ) ) {
			throw new UnsupportedOperationException( "Vector search requires a parameter for the query vector in Pinecone" );
		}
		final PineconeValue queryEmbedding = renderValue( vectorParameter );
		if ( pineconeStatement instanceof PineconeQuery search ) {
			if ( !isSameParameter( search.getQueryEmbedding(), queryEmbedding ) ) {
				throw new UnsupportedOperationException( "Pinecone only supports a single query vector per query" );
			}
			if ( !kind.space.equals( vectorSearchSpace ) ) {
				throw new UnsupportedOperationException(
						"Pinecone only supports a single distance metric per query, but got: "
								+ vectorSearchSpace + " and " + kind.space );
			}
		}
		else {
			// The retrieval of records becomes a nearest neighbor search
			final PineconeQuery search = new PineconeQuery( query() );
			search.setQueryEmbedding( queryEmbedding );
			vectorSearchSpace = kind.space;
			pineconeStatement = search;
		}
	}

	private boolean isSameParameter(PineconeValue existing, PineconeValue other) {
		final int existingIndex = ( (PineconeParameterValue) existing ).index();
		final int otherIndex = ( (PineconeParameterValue) other ).index();
		if ( existingIndex == otherIndex ) {
			return true;
		}
		// The binder also is the parameter
		return getParameterBinders().get( existingIndex ) instanceof JdbcParameter existingParameter
				&& getParameterBinders().get( otherIndex ) instanceof JdbcParameter otherParameter
				&& existingParameter.getParameterId() != null
				&& existingParameter.getParameterId().equals( otherParameter.getParameterId() );
	}

	private void addDistanceFilter(DistanceFunctionKind kind, ComparisonOperator operator, Expression expression) {
		final ComparisonOperator effectiveOperator = negated ? operator.negated() : operator;
		if ( !( pineconeStatement instanceof PineconeQuery search ) ) {
			throw new UnsupportedOperationException(
					"Pinecone only supports restricting the distance of a vector search" );
		}
		final String distanceFunction = search.getDistanceFunction();
		if ( distanceFunction != null && !distanceFunction.equals( kind.functionName ) ) {
			throw new UnsupportedOperationException(
					"Pinecone only supports restricting a single distance function per query, but got: "
							+ distanceFunction + " and " + kind.functionName );
		}
		search.addDistanceFilter(
				kind.functionName,
				PineconeOperator.fromSymbol( operatorName( effectiveOperator ) ),
				renderValue( expression )
		);
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Restrictions

	/**
	 * Applies the restriction to the current statement.
	 * Top level restrictions on the id are applied as <code>ids</code>, since Pinecone can't filter by id otherwise,
	 * and everything else is applied as <code>where</code> filter.
	 */
	private void applyRestriction(Predicate restriction) {
		if ( restriction == null || restriction.isEmpty() ) {
			return;
		}
		assert getSqlBuffer().isEmpty();
		final List<Predicate> conjuncts = new ArrayList<>();
		collectConjuncts( restriction, conjuncts );
		final List<JsonElement> filters = new ArrayList<>();
		withClause( Clause.WHERE, () -> {
			for ( Predicate conjunct : conjuncts ) {
				final List<Expression> idValues = determineIdValues( conjunct );
				if ( idValues != null ) {
					if ( filterable().getIds() != null ) {
						throw new UnsupportedOperationException( "Pinecone only supports a single restriction on the id" );
					}
					final List<PineconeValue> ids = new ArrayList<>( idValues.size() );
					for ( Expression idValue : idValues ) {
						ids.add( renderValue( idValue ) );
					}
					filterable().setIds( ids );
				}
				else {
					getSqlBuffer().setLength( 0 );
					conjunct.accept( this );
					final JsonElement filter = cleanFilter( JsonParser.parseString( getSqlBuffer().toString() ) );
					getSqlBuffer().setLength( 0 );
					if ( filter != null ) {
						filters.add( filter );
					}
				}
			}
		} );
		setWhere( filters );
	}

	private void setWhere(List<JsonElement> filters) {
		if ( filters.size() == 1 ) {
			filterable().setWhere( filters.get( 0 ).toString() );
		}
		else if ( !filters.isEmpty() ) {
			final JsonArray conjuncts = new JsonArray( filters.size() );
			filters.forEach( conjuncts::add );
			filterable().setWhere( predicate( "$and", conjuncts ).toString() );
		}
	}

	private static JsonObject predicate(String key, JsonElement value) {
		final JsonObject predicate = new JsonObject();
		predicate.add( key, value );
		return predicate;
	}

	private static JsonObject predicate(String key, String operator, JsonElement operand) {
		return predicate( key, predicate( operator, operand ) );
	}

	/**
	 * Appends a predicate that matches no record, like a comparison with null,
	 * since an equality comparison only matches records that have the key.
	 */
	private void appendUnknownPredicate() {
		// A key can't both exist and not exist
		appendSql( "{\"$and\":[" );
		appendPredicate( UNKNOWN_KEY, "$exists", () -> appendSql( true ) );
		appendSql( COMMA_SEPARATOR );
		appendPredicate( UNKNOWN_KEY, "$exists", () -> appendSql( false ) );
		appendSql( "]}" );
	}

	private void collectConjuncts(Predicate predicate, List<Predicate> conjuncts) {
		if ( predicate == null || predicate.isEmpty() ) {
			return;
		}
		if ( predicate instanceof GroupedPredicate groupedPredicate ) {
			collectConjuncts( groupedPredicate.getSubPredicate(), conjuncts );
		}
		else if ( predicate instanceof Junction junction && junction.getNature() == Junction.Nature.CONJUNCTION ) {
			for ( Predicate subPredicate : junction.getPredicates() ) {
				collectConjuncts( subPredicate, conjuncts );
			}
		}
		else if ( predicate instanceof Junction junction && junction.getPredicates().size() == 1 ) {
			collectConjuncts( junction.getPredicates().get( 0 ), conjuncts );
		}
		else {
			conjuncts.add( predicate );
		}
	}

	/**
	 * Removes the constants that were rendered for predicates which were applied in a different way.
	 *
	 * @return The cleaned filter or <code>null</code> if nothing remains
	 */
	private JsonElement cleanFilter(JsonElement filter) {
		if ( filter instanceof JsonPrimitive ) {
			return null;
		}
		final JsonObject object = filter.getAsJsonObject();
		final boolean conjunction = object.has( "$and" );
		if ( conjunction || object.has( "$or" ) ) {
			final JsonArray operands = new JsonArray();
			for ( JsonElement operand : object.get( conjunction ? "$and" : "$or" ).getAsJsonArray() ) {
				final JsonElement cleanedOperand = cleanFilter( operand );
				if ( cleanedOperand != null ) {
					operands.add( cleanedOperand );
				}
				else if ( !conjunction ) {
					throw new UnsupportedOperationException(
							"Pinecone only supports vector distance restrictions that must always hold, but found one within a disjunction" );
				}
			}
			if ( operands.isEmpty() ) {
				return null;
			}
			// The driver replaces a junction with a single operand by its operand. It must be retained here,
			// since it tells the driver how to combine the predicates for the elements of an array operand
			final JsonObject junction = new JsonObject();
			junction.add( conjunction ? "$and" : "$or", operands );
			return junction;
		}
		return filter;
	}

	private List<Expression> determineIdValues(Predicate predicate) {
		final List<Expression> idsValues;
		final Expression lhs;
		if ( predicate instanceof ComparisonPredicate comparisonPredicate
				&& isEquality( comparisonPredicate.getOperator() ) ) {
			lhs = unwrapTuple( comparisonPredicate.getLeftHandExpression() );
			idsValues = List.of( unwrapTuple( comparisonPredicate.getRightHandExpression() ) );
		}
		else if ( predicate instanceof InListPredicate inListPredicate && !inListPredicate.isNegated() ) {
			lhs = unwrapTuple( inListPredicate.getTestExpression() );
			idsValues = new ArrayList<>( inListPredicate.getListExpressions().size() );
			for ( Expression listExpression : inListPredicate.getListExpressions() ) {
				idsValues.add( unwrapTuple( listExpression ) );
			}
		}
		else if ( predicate instanceof InArrayPredicate inArrayPredicate ) {
			lhs = unwrapTuple( inArrayPredicate.getTestExpression() );
			idsValues = List.of( inArrayPredicate.getArrayParameter() );
		}
		else {
			return null;
		}
		final ColumnReference columnReference = lhs == null ? null : lhs.getColumnReference();
		if ( columnReference == null || !isIdColumn( columnReference ) ) {
			return null;
		}
		for ( Expression idsValue : idsValues ) {
			if ( !isValue( idsValue ) ) {
				return null;
			}
		}
		return idsValues;
	}

	private static boolean isEquality(ComparisonOperator operator) {
		return operator == ComparisonOperator.EQUAL || operator == ComparisonOperator.NOT_DISTINCT_FROM;
	}

	private static Expression unwrapTuple(Expression expression) {
		final SqlTuple tuple = SqlTupleContainer.getSqlTuple( expression );
		if ( tuple != null ) {
			return tuple.getExpressions().size() == 1 ? tuple.getExpressions().get( 0 ) : null;
		}
		return expression;
	}

	private boolean isIdColumn(ColumnReference columnReference) {
		return columnReference.getColumnExpression().equals( idColumn );
	}

	private static boolean isValue(Expression expression) {
		return expression != null && ( isParameter( expression ) || expression instanceof Literal );
	}

	private SelectableMapping getPrimaryKey() {
		final Statement statement = getCurrentStatement();
		final ModelPartContainer targetPart;
		if ( statement instanceof SelectStatement selectStatement ) {
			final List<TableGroup> roots = selectStatement.getQuerySpec().getFromClause().getRoots();
			targetPart = roots.get( 0 ).getModelPart();
		}
		else if ( statement instanceof MutationStatement mutationStatement ) {
			targetPart = ( (LegacyMutationTarget<?>) mutationStatement.getMutationTarget() ).getTargetPart();
		}
		else {
			throw new UnsupportedOperationException( "Unsupported statement type: " + statement );
		}
		return getPrimaryKey( targetPart );
	}

	private static SelectableMapping getPrimaryKey(ModelPartContainer targetPart) {
		final EntityMappingType entityMappingType;
		if ( targetPart instanceof PluralAttributeMapping pluralAttributeMapping ) {
			// A one-to-many association without a join table is stored in the index of the target entity
			if ( !pluralAttributeMapping.getCollectionDescriptor().isOneToMany()
					|| !( pluralAttributeMapping.getElementDescriptor() instanceof EntityCollectionPart elementPart ) ) {
				throw new UnsupportedOperationException(
						"Pinecone does not support collection tables or join tables: " + targetPart.getNavigableRole() );
			}
			entityMappingType = elementPart.getAssociatedEntityMappingType();
		}
		else {
			entityMappingType = targetPart.asEntityMappingType();
			if ( entityMappingType == null ) {
				throw new UnsupportedOperationException(
						"Pinecone does not support collection tables or join tables: " + targetPart.getNavigableRole() );
			}
		}
		final ValuedModelPart identifierMapping = entityMappingType.getIdentifierMapping();
		if ( identifierMapping.getJdbcTypeCount() != 1 ) {
			throw new UnsupportedOperationException(
					"Pinecone only supports a single column id: " + entityMappingType.getEntityName() );
		}
		return identifierMapping.getSelectable( 0 );
	}

	/**
	 * Determines the filter key for the column, which is the left hand side of a Pinecone filter predicate.
	 */
	private String filterKey(Expression expression) {
		final ColumnReference columnReference = expression == null ? null : expression.getColumnReference();
		if ( columnReference == null ) {
			throw new UnsupportedOperationException( "Pinecone only supports restrictions on columns, but got: " + expression );
		}
		final String column = columnReference.getColumnExpression();
		if ( column.equals( idColumn ) ) {
			throw new UnsupportedOperationException(
					"Pinecone only supports = and in restrictions on the id, which must always hold" );
		}
		else if ( column.equals( embeddingColumn() ) || column.equals( sparseColumn() ) ) {
			throw new UnsupportedOperationException( "Pinecone does not support restrictions on a vector" );
		}
		return column;
	}

	/**
	 * Pinecone has no null values, so a column that is null has no metadata entry. There is no way to tell
	 * that a column that is not nullable has no value, so setting such a column to null is rejected.
	 */
	private void rejectNullsForNonNullableColumns() {
		if ( pineconeStatement instanceof PineconeRecordsStatement recordsStatement && recordsStatement.getRecords() != null ) {
			for ( Map<String, PineconeValue> record : recordsStatement.getRecords() ) {
				for ( Map.Entry<String, PineconeValue> entry : record.entrySet() ) {
					final String column = entry.getKey();
					if ( !column.equals( idColumn ) && !column.equals( embeddingColumn() ) && !isNullableColumn( column ) ) {
						rejectNull( column, entry.getValue() );
					}
				}
			}
		}
	}

	private static JdbcParameter unwrapJdbcParameter(Expression expression) {
		if ( expression instanceof SqmParameterInterpretation interpretation ) {
			expression = interpretation.getResolvedExpression();
		}
		return expression instanceof JdbcParameter jdbcParameter ? jdbcParameter : null;
	}

	/**
	 * The column of the index of the current statement that is mapped to the Pinecone embedding.
	 */
	private String embeddingColumn() {
		return indexColumns().embeddingColumn();
	}

	/**
	 * The column of the index of the current statement that is mapped to the sparse vector, if any.
	 */
	private String sparseColumn() {
		return indexColumns().sparseColumn();
	}

	/**
	 * Whether the column of the index of the current statement can be null.
	 */
	private boolean isNullableColumn(String column) {
		final IndexColumns indexColumns = indexColumns();
		// A column that is not known is considered to be nullable
		return !indexColumns.columns().contains( column ) || indexColumns.nullableColumns().contains( column );
	}

	private void rejectNull(String column, PineconeValue value) {
		final String message = "The column [" + column + "] of the index [" + pineconeStatement.getIndex()
				+ "] is not nullable, so it can't be set to null";
		if ( value instanceof PineconeNullValue ) {
			throw new UnsupportedOperationException( message );
		}
		// The values of an entity mutation are checked by Hibernate ORM, and are not bound through parameter binders
		if ( value instanceof PineconeParameterValue parameterValue && getCurrentStatement() instanceof MutationStatement
				&& getParameterBinders().get( parameterValue.index() ) instanceof JdbcParameter parameter ) {
			addNullCheckParameter( parameter, null, message );
		}
	}

	/**
	 * Registers an additional parameter, which is bound to the given value if the value of the given parameter is null,
	 * and to null otherwise, or which rejects a null value with the given message.
	 *
	 * @return the position of the additional parameter
	 */
	private int addNullCheckParameter(JdbcParameter parameter, PineconeValue nullValue, String nullRejectionMessage) {
		final JdbcMapping stringMapping = getSessionFactory().getTypeConfiguration()
				.getBasicTypeForJavaType( String.class );
		return addParameterBinder(
				new JdbcParameterImpl( stringMapping ),
				(statement, startPosition, jdbcParameterBindings, executionContext) -> {
					final JdbcParameterBinding binding = jdbcParameterBindings.getBinding( parameter );
					if ( binding == null ) {
						throw new ExecutionException( "JDBC parameter value not bound - " + parameter );
					}
					if ( binding.getBindValue() != null ) {
						statement.setNull( startPosition, Types.VARCHAR );
					}
					else if ( nullRejectionMessage != null ) {
						throw new SQLException( nullRejectionMessage );
					}
					else if ( nullValue instanceof PineconeBooleanValue booleanValue ) {
						statement.setBoolean( startPosition, booleanValue.value() );
					}
					else {
						statement.setString( startPosition, ( (PineconeStringValue) nullValue ).value() );
					}
				}
		);
	}

	private void appendNullnessPredicate(String key, boolean isNull) {
		// Pinecone has no null values, so a column that is null has no metadata entry
		appendPredicate( key, "$exists", () -> appendSql( !isNull ) );
	}

	/**
	 * Appends a predicate with a negative operator like <code>$ne</code>. Pinecone also matches records that have
	 * no value for the key in that case, which is prevented by requiring a value.
	 */
	private void appendNullRejectingPredicate(String key, String operator, Runnable operandRenderer) {
		appendNullRejectingPredicate( key, () -> appendPredicate( key, operator, operandRenderer ) );
	}

	private void appendNullRejectingPredicate(String key, Runnable predicateRenderer) {
		if ( isNullableColumn( key ) ) {
			appendSql( "{\"$and\":[" );
			predicateRenderer.run();
			appendSql( COMMA_SEPARATOR );
			appendNullnessPredicate( key, false );
			appendSql( "]}" );
		}
		else {
			predicateRenderer.run();
		}
	}

	private void appendPredicate(String key, String operator, boolean nullRejecting, Runnable operandRenderer) {
		if ( nullRejecting ) {
			appendNullRejectingPredicate( key, operator, operandRenderer );
		}
		else {
			appendPredicate( key, operator, operandRenderer );
		}
	}

	private void appendPredicate(String key, String operator, Runnable operandRenderer) {
		appendSql( '{' );
		appendSql( new JsonPrimitive( key ).toString() );
		appendSql( ":{\"" );
		appendSql( operator );
		appendSql( "\":" );
		operandRenderer.run();
		appendSql( "}}" );
	}

	private void renderOperand(Expression expression) {
		final Expression operand = unwrapTuple( expression );
		if ( operand != null && isParameter( operand ) ) {
			operand.accept( this );
		}
		else if ( operand instanceof Literal ) {
			final Object literalValue = getLiteralValue( operand );
			// The driver takes care of the comparison with null
			appendSql( literalValue == null ? "null" : PineconeJsonHelper.toJson( toValue( literalValue ) ) );
		}
		else {
			throw new UnsupportedOperationException(
					"Pinecone only supports comparing a column with a literal or parameter, but got: " + expression );
		}
	}

	private static PineconeValue toValue(Object value) {
		if ( value == null ) {
			return new PineconeNullValue();
		}
		else if ( value instanceof Number number ) {
			return new PineconeNumberValue( number );
		}
		else if ( value instanceof Boolean bool ) {
			return new PineconeBooleanValue( bool );
		}
		// The driver stores a temporal value as milliseconds since the epoch in UTC
		else if ( value instanceof java.util.Date date ) {
			return new PineconeNumberValue( date.getTime() );
		}
		else if ( value instanceof java.util.Calendar calendar ) {
			return new PineconeNumberValue( calendar.getTimeInMillis() );
		}
		else if ( value instanceof java.time.Instant instant ) {
			return new PineconeNumberValue( instant.toEpochMilli() );
		}
		else if ( value instanceof java.time.OffsetDateTime offsetDateTime ) {
			return new PineconeNumberValue( offsetDateTime.toInstant().toEpochMilli() );
		}
		else if ( value instanceof java.time.ZonedDateTime zonedDateTime ) {
			return new PineconeNumberValue( zonedDateTime.toInstant().toEpochMilli() );
		}
		else if ( value instanceof java.time.LocalDateTime dateTime ) {
			return new PineconeNumberValue( dateTime.toInstant( java.time.ZoneOffset.UTC ).toEpochMilli() );
		}
		else if ( value instanceof java.time.LocalDate date ) {
			return new PineconeNumberValue( date.atStartOfDay().toInstant( java.time.ZoneOffset.UTC ).toEpochMilli() );
		}
		else if ( value instanceof java.time.LocalTime time ) {
			return new PineconeNumberValue(
					time.atDate( java.time.LocalDate.EPOCH ).toInstant( java.time.ZoneOffset.UTC ).toEpochMilli() );
		}
		else {
			return new PineconeStringValue( value.toString() );
		}
	}

	private static String operatorName(ComparisonOperator operator) {
		return switch ( operator ) {
			case EQUAL -> "$eq";
			case NOT_EQUAL -> "$ne";
			// The comparison with null is handled separately for the null-safe operators
			case NOT_DISTINCT_FROM -> "$eq";
			case DISTINCT_FROM -> "$ne";
			case LESS_THAN -> "$lt";
			case LESS_THAN_OR_EQUAL -> "$lte";
			case GREATER_THAN -> "$gt";
			case GREATER_THAN_OR_EQUAL -> "$gte";
		};
	}

	@Override
	protected void renderJunction(Junction junction) {
		final List<Predicate> predicates = new ArrayList<>( junction.getPredicates().size() );
		for ( Predicate predicate : junction.getPredicates() ) {
			if ( !predicate.isEmpty() ) {
				predicates.add( predicate );
			}
		}
		if ( predicates.isEmpty() ) {
			appendSql( TRUE_CONSTANT );
		}
		else if ( predicates.size() == 1 ) {
			predicates.get( 0 ).accept( this );
		}
		else {
			// Negation is pushed down, so the nature of the junction has to be flipped
			final boolean conjunction = ( junction.getNature() == Junction.Nature.CONJUNCTION ) != negated;
			appendSql( conjunction ? "{\"$and\":[" : "{\"$or\":[" );
			String separator = NO_SEPARATOR;
			for ( Predicate predicate : predicates ) {
				appendSql( separator );
				predicate.accept( this );
				separator = COMMA_SEPARATOR;
			}
			appendSql( "]}" );
		}
	}

	@Override
	protected void renderGroupedPredicate(GroupedPredicate groupedPredicate) {
		if ( groupedPredicate.isEmpty() ) {
			appendSql( TRUE_CONSTANT );
		}
		else {
			groupedPredicate.getSubPredicate().accept( this );
		}
	}

	@Override
	protected void renderNegatedPredicate(NegatedPredicate negatedPredicate) {
		if ( negatedPredicate.isEmpty() ) {
			appendSql( TRUE_CONSTANT );
		}
		else {
			negated = !negated;
			try {
				negatedPredicate.getPredicate().accept( this );
			}
			finally {
				negated = !negated;
			}
		}
	}

	@Override
	protected void renderComparison(Expression lhs, ComparisonOperator operator, Expression rhs) {
		final DistanceFunctionKind lhsKind = lhs instanceof FunctionExpression functionExpression
				? DistanceFunctionKind.of( functionExpression )
				: null;
		final DistanceFunctionKind rhsKind = rhs instanceof FunctionExpression functionExpression
				? DistanceFunctionKind.of( functionExpression )
				: null;
		if ( lhsKind != null ) {
			addVectorSearch( lhsKind, (FunctionExpression) lhs );
			addDistanceFilter( lhsKind, operator, rhs );
			appendSql( TRUE_CONSTANT );
		}
		else if ( rhsKind != null ) {
			addVectorSearch( rhsKind, (FunctionExpression) rhs );
			addDistanceFilter( rhsKind, operator.invert(), lhs );
			appendSql( TRUE_CONSTANT );
		}
		else {
			final Expression column;
			final Expression value;
			final ComparisonOperator columnOperator;
			if ( unwrapTuple( lhs ) != null && unwrapTuple( lhs ).getColumnReference() != null ) {
				column = unwrapTuple( lhs );
				value = rhs;
				columnOperator = operator;
			}
			else {
				column = unwrapTuple( rhs );
				value = lhs;
				columnOperator = operator.invert();
			}
			final ComparisonOperator effectiveOperator = negated ? columnOperator.negated() : columnOperator;
			final String key = filterKey( column );
			final Expression operand = unwrapTuple( value );
			if ( operand instanceof Literal && getLiteralValue( operand ) == null ) {
				if ( effectiveOperator == ComparisonOperator.DISTINCT_FROM
						|| effectiveOperator == ComparisonOperator.NOT_DISTINCT_FROM ) {
					appendNullnessPredicate( key, effectiveOperator == ComparisonOperator.NOT_DISTINCT_FROM );
				}
				else {
					// A comparison with null is never true
					appendUnknownPredicate();
				}
				return;
			}
			final boolean nullSafe = effectiveOperator == ComparisonOperator.DISTINCT_FROM
					|| effectiveOperator == ComparisonOperator.NOT_DISTINCT_FROM;
			final JdbcParameter operandParameter = nullSafe ? unwrapJdbcParameter( operand ) : null;
			if ( operandParameter == null ) {
				appendPredicate(
						key,
						operatorName( effectiveOperator ),
						// As opposed to the distinct from operator, the not equal operator must not match null
						effectiveOperator == ComparisonOperator.NOT_EQUAL,
						() -> renderOperand( value )
				);
			}
			else {
				// The value of the parameter might be null. A comparison with null is never true,
				// so test whether the column has a value, if the value of the parameter is null.
				// The driver ignores the test if the additional parameter is null
				appendSql( "{\"$or\":[" );
				appendPredicate( key, operatorName( effectiveOperator ), () -> renderOperand( value ) );
				appendSql( COMMA_SEPARATOR );
				final int markerPosition = addNullCheckParameter(
						operandParameter,
						new PineconeBooleanValue( effectiveOperator == ComparisonOperator.DISTINCT_FROM ),
						null
				);
				appendPredicate(
						key,
						"$exists",
						() -> appendSql( PineconeJsonHelper.toJson( new PineconeParameterValue( markerPosition - 1 ) ) )
				);
				appendSql( "]}" );
			}
		}
	}

	@Override
	protected void renderBetweenPredicate(BetweenPredicate betweenPredicate) {
		final Expression expression = betweenPredicate.getExpression();
		final boolean effectivelyNegated = betweenPredicate.isNegated() != negated;
		final DistanceFunctionKind kind;
		if ( expression instanceof FunctionExpression functionExpression
				&& ( kind = DistanceFunctionKind.of( functionExpression ) ) != null ) {
			if ( effectivelyNegated ) {
				throw new UnsupportedOperationException( "Pinecone does not support a negated between on a vector distance" );
			}
			addVectorSearch( kind, functionExpression );
			addDistanceFilter( kind, ComparisonOperator.GREATER_THAN_OR_EQUAL, betweenPredicate.getLowerBound() );
			addDistanceFilter( kind, ComparisonOperator.LESS_THAN_OR_EQUAL, betweenPredicate.getUpperBound() );
			appendSql( TRUE_CONSTANT );
			return;
		}
		final String key = filterKey( expression );
		appendSql( effectivelyNegated ? "{\"$or\":[" : "{\"$and\":[" );
		appendPredicate( key, effectivelyNegated ? "$lt" : "$gte", () -> renderOperand( betweenPredicate.getLowerBound() ) );
		appendSql( COMMA_SEPARATOR );
		appendPredicate( key, effectivelyNegated ? "$gt" : "$lte", () -> renderOperand( betweenPredicate.getUpperBound() ) );
		appendSql( "]}" );
	}

	@Override
	protected void renderInListPredicate(InListPredicate inListPredicate) {
		final List<Expression> listExpressions = inListPredicate.getListExpressions();
		if ( listExpressions.isEmpty() ) {
			throw new UnsupportedOperationException( "Pinecone does not support an empty in list" );
		}
		appendPredicate(
				filterKey( unwrapTuple( inListPredicate.getTestExpression() ) ),
				inListPredicate.isNegated() != negated ? "$nin" : "$in",
				inListPredicate.isNegated() != negated,
				() -> {
					appendSql( '[' );
					String separator = NO_SEPARATOR;
					for ( Expression listExpression : listExpressions ) {
						appendSql( separator );
						renderOperand( listExpression );
						separator = COMMA_SEPARATOR;
					}
					appendSql( ']' );
				}
		);
	}

	@Override
	protected void renderInArrayPredicate(InArrayPredicate inArrayPredicate) {
		// The driver expands the array that is bound to the parameter
		appendPredicate(
				filterKey( unwrapTuple( inArrayPredicate.getTestExpression() ) ),
				negated ? "$nin" : "$in",
				negated,
				() -> inArrayPredicate.getArrayParameter().accept( this )
		);
	}

	@Override
	protected void renderLikePredicateExpression(LikePredicate likePredicate) {
		throw new UnsupportedOperationException( "Pinecone does not support like, since it has no pattern matching" );
	}

	@Override
	protected void renderNullnessPredicate(NullnessPredicate nullnessPredicate) {
		final ColumnReference columnReference = nullnessPredicate.getExpression().getColumnReference();
		if ( columnReference != null
				&& nullnessPredicate.isNegated() != negated
				&& ( isIdColumn( columnReference ) || embeddingColumn().equals( columnReference.getColumnExpression() ) ) ) {
			// Pinecone requires an id and embedding for every record
			appendSql( TRUE_CONSTANT );
		}
		else if ( columnReference != null ) {
			appendNullnessPredicate(
					filterKey( nullnessPredicate.getExpression() ),
					nullnessPredicate.isNegated() == negated
			);
		}
		else {
			throw new UnsupportedOperationException(
					"Pinecone only supports null predicates on columns, but got: " + nullnessPredicate.getExpression() );
		}
	}

	@Override
	protected void renderBooleanExpressionPredicate(BooleanExpressionPredicate booleanExpressionPredicate) {
		final Expression expression = booleanExpressionPredicate.getExpression();
		if ( expression.getColumnReference() == null ) {
			final boolean previousNegated = negated;
			negated = booleanExpressionPredicate.isNegated() != negated;
			try {
				// E.g. a function that renders a predicate
				expression.accept( this );
			}
			finally {
				negated = previousNegated;
			}
		}
		else {
			final boolean value = booleanExpressionPredicate.isNegated() == negated;
			appendPredicate( filterKey( expression ), "$eq", () -> appendSql( value ) );
		}
	}

	/**
	 * The kinds of predicates on an array column.
	 */
	enum ArrayPredicateKind {
		/**
		 * The array contains the element.
		 */
		CONTAINS,
		/**
		 * The array contains all elements of another array.
		 */
		INCLUDES,
		/**
		 * The array contains any element of another array.
		 */
		INTERSECTS
	}

	/**
	 * Renders a predicate on an array column, see {@link PineconeArrayContainsFunction}.
	 * Pinecone can only test whether an array contains an element. The driver replaces a comparison with an array
	 * as operand by one comparison per element, which become operands of the junction that directly contains
	 * the comparison. So the comparison is wrapped in a junction that tells how to combine the comparisons.
	 */
	/**
	 * Renders a filter with a text-match operator, which only the Documents API of Pinecone supports.
	 */
	void renderTextMatchPredicate(String operator, Expression text, Expression query) {
		final String key = filterKey( text );
		if ( !isValue( query ) ) {
			throw new UnsupportedOperationException(
					"Pinecone only supports matching a text with a literal or parameter, but got: " + query );
		}
		// The text-match operators have no negated form
		if ( negated ) {
			appendSql( "{\"$not\":" );
		}
		appendPredicate( key, operator, () -> renderOperand( query ) );
		if ( negated ) {
			appendSql( '}' );
		}
	}

	void renderArrayPredicate(ArrayPredicateKind kind, Expression haystack, Expression needle) {
		final String key = filterKey( haystack );
		final String junction = switch ( kind ) {
			case CONTAINS -> null;
			// Negation is pushed down, so the nature of the junction has to be flipped
			case INCLUDES -> negated ? "$or" : "$and";
			case INTERSECTS -> negated ? "$and" : "$or";
		};
		final Runnable predicateRenderer = () -> {
			if ( junction != null ) {
				appendSql( "{\"" + junction + "\":[" );
			}
			appendPredicate(
					key,
					negated ? "$not_contains" : "$contains",
					() -> {
						if ( isValue( needle ) ) {
							renderOperand( needle );
						}
						else {
							// E.g. an array constructor
							needle.accept( this );
						}
					}
			);
			if ( junction != null ) {
				appendSql( "]}" );
			}
		};
		if ( negated ) {
			appendNullRejectingPredicate( key, predicateRenderer );
		}
		else {
			predicateRenderer.run();
		}
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Values

	/**
	 * Renders the value expression as value, which is a parameter marker for parameters.
	 */
	private PineconeValue renderValue(Expression expression) {
		if ( isParameter( expression )
				|| expression instanceof ColumnWriteFragment columnWriteFragment
						&& columnWriteFragment.getParameters().size() == 1 ) {
			final String oldBuffer = getSqlBuffer().toString();
			getSqlBuffer().setLength( 0 );
			lastParameterPosition = -1;

			expression.accept( this );

			getSqlBuffer().setLength( 0 );
			getSqlBuffer().append( oldBuffer );
			if ( lastParameterPosition == -1 ) {
				throw new UnsupportedOperationException( "Expected a parameter but got: " + expression );
			}
			return new PineconeParameterValue( lastParameterPosition - 1 );
		}
		else if ( expression instanceof ColumnWriteFragment columnWriteFragment ) {
			if ( !columnWriteFragment.getParameters().isEmpty() ) {
				throw new UnsupportedOperationException(
						"Pinecone only supports simple column write fragments, but got: " + columnWriteFragment.getFragment() );
			}
			final JdbcType jdbcType = columnWriteFragment.getSqlTypedMapping().getJdbcMapping().getJdbcType();
			final String fragment = columnWriteFragment.getFragment();
			if ( "null".equalsIgnoreCase( fragment ) ) {
				return new PineconeNullValue();
			}
			else if ( fragment.startsWith( "\"" ) ) {
				// String literals are rendered as JSON by the dialect
				return PineconeJsonHelper.parseValue( fragment );
			}
			else if ( jdbcType.isInteger() ) {
				return new PineconeNumberValue( Long.parseLong( fragment ) );
			}
			else if ( jdbcType.isNumber() ) {
				return new PineconeNumberValue( Double.parseDouble( fragment ) );
			}
			else if ( jdbcType.isString() ) {
				return new PineconeStringValue( QuotingHelper.unquoteStringLiteral( fragment ) );
			}
			else if ( "true".equals( fragment ) || "false".equals( fragment ) ) {
				return new PineconeBooleanValue( Boolean.parseBoolean( fragment ) );
			}
			else {
				throw new IllegalArgumentException( "Unsupported jdbc type for literal value rendering: " + jdbcType );
			}
		}
		else if ( expression instanceof Literal ) {
			return toValue( getLiteralValue( expression ) );
		}
		throw new UnsupportedOperationException(
				"Pinecone only supports literals and parameters as values, but got: " + expression );
	}

	@Override
	protected void renderCasted(Expression expression) {
		if ( expression instanceof JdbcParameter jdbcParameter ) {
			renderBoundParameter( jdbcParameter );
		}
		else if ( expression instanceof SqmParameterInterpretation parameterInterpretation
				&& parameterInterpretation.getResolvedExpression() instanceof JdbcParameter jdbcParameter ) {
			renderBoundParameter( jdbcParameter );
		}
		else {
			throw new UnsupportedOperationException( "Casts are not supported by Pinecone" );
		}
	}

	@Override
	protected void renderWrappedParameter(JdbcParameter jdbcParameter) {
		renderBoundParameter( jdbcParameter );
	}

	@Override
	protected void renderParameterAsParameter(int position, JdbcParameter jdbcParameter) {
		lastParameterPosition = position;
		appendSql( PineconeJsonHelper.toJson( new PineconeParameterValue( position - 1 ) ) );
	}

	@Override
	protected void renderColumnWriteFragment(ColumnWriteFragment columnWriteFragment) {
		if ( columnWriteFragment.getParameters().isEmpty() ) {
			super.renderColumnWriteFragment( columnWriteFragment );
		}
		else if ( columnWriteFragment.getParameters().size() > 1 || !columnWriteFragment.getFragment().equals( "?" ) ) {
			throw new UnsupportedOperationException(
					"Pinecone only supports simple column write fragments, but got: " + columnWriteFragment.getFragment() );
		}
		else {
			// Render the parameter marker and register the parameter handling
			renderBoundParameter( columnWriteFragment.getParameters().iterator().next() );
		}
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Table mutations

	private ModelPartContainer targetPart(AbstractTableMutation<?> mutation) {
		return ( (LegacyMutationTarget<?>) mutation.getMutationTarget() ).getTargetPart();
	}

	@Override
	protected void renderStandardTableInsert(TableInsertStandard tableInsert) {
		if ( tableInsert.getNumberOfReturningColumns() > 0 ) {
			throw new UnsupportedOperationException( "Pinecone does not support generated values" );
		}
		withClause( Clause.INSERT, () -> {
			pineconeStatement = new PineconeAdd( tableInsert.getMutatingTable().getTableName() );
			final ModelPartContainer targetPart = targetPart( tableInsert );
			idColumn = getPrimaryKey( targetPart ).getSelectionExpression();
			registerAffectedTable( tableInsert.getMutatingTable().getTableName() );

			withClause( Clause.VALUES, () -> {
				final Map<String, PineconeValue> record = records().addRecord();
				tableInsert.forEachValueBinding( (columnPosition, columnValueBinding) -> {
					final ColumnWriteFragment valueExpression = columnValueBinding.getValueExpression();
					if ( valueExpression.getParameters().isEmpty()
							&& !( valueExpression.getSqlTypedMapping() instanceof DiscriminatorMapping ) ) {
						throw new UnsupportedOperationException( "Need a simple parameter expression for inserts" );
					}
					record.put(
							columnValueBinding.getColumnReference().getColumnExpression(),
							renderValue( valueExpression )
					);
				} );
				addDefaultEmbeddingIfNeeded( record, targetPart );
			} );
		} );
		finishStatement();
	}

	@Override
	protected void renderStandardTableUpdate(TableUpdateStandard tableUpdate) {
		if ( tableUpdate.getWhereFragment() != null ) {
			throw new UnsupportedOperationException( "SQL restrictions are not supported for updates by Pinecone" );
		}
		else if ( tableUpdate.getNumberOfReturningColumns() > 0 ) {
			throw new UnsupportedOperationException( "Returning clause is not supported for updates by Pinecone" );
		}

		withClause( Clause.UPDATE, () -> {
			pineconeStatement = new PineconeUpdate( tableUpdate.getMutatingTable().getTableName() );
			idColumn = getPrimaryKey( targetPart( tableUpdate ) ).getSelectionExpression();
			registerAffectedTable( tableUpdate.getMutatingTable().getTableName() );

			final Map<String, PineconeValue> record = records().addRecord();
			withClause( Clause.SET, () -> tableUpdate.forEachValueBinding( (columnPosition, columnValueBinding) -> record.put(
					columnValueBinding.getColumnReference().getColumnExpression(),
					renderValue( columnValueBinding.getValueExpression() )
			) ) );
			withClause( Clause.WHERE, () -> applyTableRestrictions( tableUpdate ) );
		} );
		finishStatement();
	}

	@Override
	protected void renderStandardTableDelete(TableDeleteStandard tableDelete) {
		if ( tableDelete.getWhereFragment() != null ) {
			throw new UnsupportedOperationException( "SQL restrictions are not supported for deletes by Pinecone" );
		}
		pineconeStatement = new PineconeDelete( tableDelete.getMutatingTable().getTableName() );
		idColumn = getPrimaryKey( targetPart( tableDelete ) ).getSelectionExpression();
		registerAffectedTable( tableDelete.getMutatingTable().getTableName() );

		withClause( Clause.WHERE, () -> applyTableRestrictions( tableDelete ) );
		finishStatement();
	}

	/**
	 * Applies the key restrictions of the mutation. A restriction on the id column becomes an id restriction,
	 * whereas other restrictions e.g. on a foreign key or discriminator column become metadata filters.
	 */
	private void applyTableRestrictions(AbstractRestrictedTableMutation<?> mutation) {
		final EntityMappingType entityMappingType = targetPart( mutation ).asEntityMappingType();
		final String versionColumn = entityMappingType == null || entityMappingType.getVersionMapping() == null
				? null
				: entityMappingType.getVersionMapping().getSelectionExpression();
		final List<PineconeValue> ids = new ArrayList<>( 1 );
		final List<JsonElement> filters = new ArrayList<>();
		mutation.forEachKeyBinding( (position, columnValueBinding) ->
				addTableRestriction( columnValueBinding, ids, filters ) );
		mutation.forEachOptimisticLockBinding( (position, columnValueBinding) -> {
			if ( columnValueBinding.getColumnReference().getColumnExpression().equals( versionColumn ) ) {
				throw new UnsupportedOperationException( "Optimistic locking is not supported by Pinecone" );
			}
			addTableRestriction( columnValueBinding, ids, filters );
		} );
		if ( !ids.isEmpty() ) {
			filterable().setIds( ids );
		}
		setWhere( filters );
	}

	private void addTableRestriction(ColumnValueBinding columnValueBinding, List<PineconeValue> ids, List<JsonElement> filters) {
		final String column = columnValueBinding.getColumnReference().getColumnExpression();
		if ( columnValueBinding.getValueExpression() == null ) {
			if ( column.equals( idColumn )
					|| column.equals( embeddingColumn() ) || column.equals( sparseColumn() ) ) {
				throw new UnsupportedOperationException(
						"Pinecone does not support null restrictions, but got one for column: " + column );
			}
			filters.add( predicate( column, "$exists", new JsonPrimitive( false ) ) );
			return;
		}
		final PineconeValue value = renderValue( columnValueBinding.getValueExpression() );
		if ( column.equals( idColumn ) ) {
			ids.add( value );
		}
		else if ( column.equals( embeddingColumn() ) || column.equals( sparseColumn() ) ) {
			throw new UnsupportedOperationException(
					"Pinecone does not support equality restrictions on the column: " + column );
		}
		else {
			filters.add( predicate( column, "$eq", JsonParser.parseString( PineconeJsonHelper.toJson( value ) ) ) );
		}
	}

	@Override
	protected void renderCustomTableInsert(TableInsertCustomSql tableInsert) {
		throw new UnsupportedOperationException( "Custom SQL is not supported by Pinecone" );
	}

	@Override
	protected void renderCustomTableDelete(TableDeleteCustomSql tableDelete) {
		throw new UnsupportedOperationException( "Custom SQL is not supported by Pinecone" );
	}

	@Override
	protected void renderCustomTableUpdate(TableUpdateCustomSql tableUpdate) {
		throw new UnsupportedOperationException( "Custom SQL is not supported by Pinecone" );
	}

	@Override
	protected void renderOptionalTableUpdate(OptionalTableUpdate tableUpdate) {
		throw new UnsupportedOperationException( "Optional table updates are not supported by Pinecone" );
	}

	/**
	 * Creates the operation for an upsert, which is translated to the upsert operation of Pinecone.
	 */
	public MutationOperation createUpsertOperation(OptionalTableUpdate optionalTableUpdate) {
		if ( optionalTableUpdate.getNumberOfOptimisticLockBindings() > 0 ) {
			throw new UnsupportedOperationException( "Optimistic locking is not supported by Pinecone" );
		}
		return DeleteOrUpsertOperation.create( optionalTableUpdate, () -> {
			renderUpsert( optionalTableUpdate );
			return new UpsertOperation(
					optionalTableUpdate.getMutatingTable().getTableMapping(),
					optionalTableUpdate.getMutationTarget(),
					getSql(),
					// Pinecone does not report whether a record was created or updated
					new Expectation.None(),
					getParameterBinders()
			);
		} );
	}

	private void renderUpsert(OptionalTableUpdate optionalTableUpdate) {
		pineconeStatement = new PineconeUpsert( optionalTableUpdate.getMutatingTable().getTableName() );
		final ModelPartContainer targetPart = targetPart( optionalTableUpdate );
		idColumn = getPrimaryKey( targetPart ).getSelectionExpression();
		registerAffectedTable( optionalTableUpdate.getMutatingTable().getTableName() );

		final Map<String, PineconeValue> record = records().addRecord();
		withClause( Clause.VALUES, () -> {
			for ( ColumnValueBinding keyBinding : optionalTableUpdate.getKeyBindings() ) {
				record.put(
						keyBinding.getColumnReference().getColumnExpression(),
						renderValue( keyBinding.getValueExpression() )
				);
			}
			for ( ColumnValueBinding valueBinding : optionalTableUpdate.getValueBindings() ) {
				record.put(
						valueBinding.getColumnReference().getColumnExpression(),
						renderValue( valueBinding.getValueExpression() )
				);
			}
			addDefaultEmbeddingIfNeeded( record, targetPart );
		} );
		finishStatement();
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Unsupported

	private static UnsupportedOperationException unsupported(String feature) {
		return new UnsupportedOperationException( feature + " is not supported by Pinecone" );
	}

	@Override
	protected void renderBinaryArithmeticExpression(BinaryArithmeticExpression arithmeticExpression) {
		throw unsupported( "Arithmetic" );
	}

	@Override
	protected void renderNestedColumnReference(NestedColumnReference nestedColumnReference) {
		throw unsupported( "A nested column reference" );
	}

	@Override
	protected void renderAggregateColumnWriteExpression(AggregateColumnWriteExpression aggregateColumnWriteExpression) {
		throw unsupported( "An aggregate column" );
	}

	@Override
	protected void renderExtractUnit(ExtractUnit extractUnit) {
		throw unsupported( "Extract" );
	}

	@Override
	protected void renderFormat(Format format) {
		throw unsupported( "Format" );
	}

	@Override
	protected void renderDistinct(Distinct distinct) {
		throw unsupported( "Distinct" );
	}

	@Override
	protected void renderOverflow(Overflow overflow) {
		throw unsupported( "Overflow" );
	}

	@Override
	protected void renderTrimSpecification(TrimSpecification trimSpecification) {
		throw unsupported( "Trim" );
	}

	@Override
	protected void renderCastTarget(CastTarget castTarget) {
		throw unsupported( "Cast" );
	}

	@Override
	protected void renderAnsiCaseSearchedExpression(CaseSearchedExpression caseSearchedExpression, Consumer<Expression> resultRenderer) {
		throw unsupported( "Case" );
	}

	@Override
	protected void renderAnsiCaseSimpleExpression(CaseSimpleExpression caseSimpleExpression, Consumer<Expression> resultRenderer) {
		throw unsupported( "Case" );
	}

	@Override
	protected void renderAny(Any any) {
		throw unsupported( "A subquery" );
	}

	@Override
	protected void renderEvery(Every every) {
		throw unsupported( "A subquery" );
	}

	@Override
	protected void renderSummarization(Summarization every) {
		throw unsupported( "Summarization" );
	}

	@Override
	protected void renderOver(Over<?> over) {
		throw unsupported( "A window function" );
	}

	@Override
	protected void renderSqlSelectionExpression(SqlSelectionExpression expression) {
		throw unsupported( "A selection reference" );
	}

	@Override
	protected void renderEntityTypeLiteral(EntityTypeLiteral expression) {
		throw unsupported( "An entity type literal" );
	}

	@Override
	protected void renderEmbeddableTypeLiteral(EmbeddableTypeLiteral expression) {
		throw unsupported( "An embeddable type literal" );
	}

	@Override
	protected void renderTuple(SqlTuple tuple) {
		throw unsupported( "A tuple" );
	}

	@Override
	protected void renderCollation(Collation collation) {
		throw unsupported( "Collation" );
	}

	@Override
	protected void renderUnaryOperationExpression(UnaryOperation unaryOperationExpression) {
		throw unsupported( "A unary operation" );
	}

	@Override
	protected void renderModifiedSubQueryExpression(ModifiedSubQueryExpression expression) {
		throw unsupported( "A subquery" );
	}

	@Override
	protected void renderFilterPredicate(FilterPredicate filterPredicate) {
		throw unsupported( "A filter" );
	}

	@Override
	protected void renderFilterFragmentPredicate(FilterPredicate.FilterFragmentPredicate fragmentPredicate) {
		throw unsupported( "A filter" );
	}

	@Override
	protected void renderSqlFragmentPredicate(SqlFragmentPredicate predicate) {
		throw unsupported( "A SQL fragment" );
	}

	@Override
	protected void renderInSubQueryPredicate(InSubQueryPredicate inSubQueryPredicate) {
		throw unsupported( "A subquery" );
	}

	@Override
	protected void renderExistsPredicate(ExistsPredicate existsPredicate) {
		throw unsupported( "A subquery" );
	}

	@Override
	protected void renderThruthnessPredicate(ThruthnessPredicate predicate) {
		throw unsupported( "A truth predicate" );
	}

	@Override
	protected void renderDurationUnit(DurationUnit durationUnit) {
		throw unsupported( "A duration" );
	}

	@Override
	protected void renderDuration(Duration duration) {
		throw unsupported( "A duration" );
	}

	@Override
	protected void renderConversion(Conversion conversion) {
		throw unsupported( "A conversion" );
	}
}
