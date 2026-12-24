/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.hibernate.Locking;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.qdrant.QdrantTypes;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;
import org.hibernate.qdrant.jdbc.QdrantBooleanValue;
import org.hibernate.qdrant.jdbc.QdrantNullValue;
import org.hibernate.qdrant.jdbc.QdrantNumberValue;
import org.hibernate.qdrant.jdbc.QdrantOperator;
import org.hibernate.qdrant.jdbc.QdrantParameterValue;
import org.hibernate.qdrant.jdbc.QdrantStringValue;
import org.hibernate.qdrant.jdbc.QdrantValue;
import org.hibernate.qdrant.jdbc.AbstractQdrantDataStatement;
import org.hibernate.qdrant.jdbc.AbstractQdrantFilterableStatement;
import org.hibernate.qdrant.jdbc.AbstractQdrantQuery;
import org.hibernate.qdrant.jdbc.QdrantAdd;
import org.hibernate.qdrant.jdbc.QdrantDelete;
import org.hibernate.qdrant.jdbc.QdrantGet;
import org.hibernate.qdrant.jdbc.QdrantQuery;
import org.hibernate.qdrant.jdbc.QdrantRecordsStatement;
import org.hibernate.qdrant.jdbc.QdrantUpdate;
import org.hibernate.qdrant.jdbc.QdrantUpsert;
import org.hibernate.qdrant.jdbc.QdrantStatementDefinition;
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
import org.hibernate.metamodel.mapping.ModelPartContainer;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.query.SortDirection;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.sqm.ComparisonOperator;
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
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.model.LegacyMutationTarget;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.type.descriptor.jdbc.ArrayJdbcType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.jdbc.JdbcType;

import java.util.ArrayList;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.HashSet;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Consumer;

import static org.hibernate.qdrant.jdbc.QdrantJsonHelper.DISTANCE_FIELD_PREFIX;

/**
 * Translates SQL AST to a {@link QdrantStatementDefinition}.
 * <p>
 * Predicates are rendered as JSON text of a Qdrant filter into the SQL buffer, which is then parsed.
 * A negated Qdrant condition also matches points that have no value for the payload key, which is not what
 * a negated predicate means, so negations are pushed down to the conditions, which then require a value.
 */
public class QdrantSqlAstTranslator<T extends JdbcOperation> extends AbstractSqlAstTranslator<T> {

	/**
	 * Rendered instead of a predicate that was applied in a different way e.g. a vector distance restriction.
	 */
	private static final String TRUE_CONSTANT = "true";

	private AbstractQdrantDataStatement qdrantStatement;

	private AbstractQdrantQuery query() {
		if ( qdrantStatement instanceof AbstractQdrantQuery query ) {
			return query;
		}
		throw new UnsupportedOperationException( "Qdrant only supports this for select queries" );
	}

	private AbstractQdrantFilterableStatement filterable() {
		if ( qdrantStatement instanceof AbstractQdrantFilterableStatement filterable ) {
			return filterable;
		}
		throw new UnsupportedOperationException( "Qdrant does not support restrictions for this statement" );
	}

	private QdrantRecordsStatement records() {
		return (QdrantRecordsStatement) qdrantStatement;
	}
	private boolean negated;
	// The metric of the distance functions of the vector search of the statement
	private String vectorSearchMetric;
	private int lastParameterPosition;

	public QdrantSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	/**
	 * The driver refers to the id of a point through a reserved name and to a named vector through a prefix,
	 * whereas every other name refers to a payload entry. The fields need no labels, since a result is read by position.
	 * <p>
	 * Qdrant normalizes the float vectors that use the cosine metric, so the original data of such a vector column
	 * is additionally written to a payload entry with the name of the vector column and read from there,
	 * if that is enabled. The driver is not aware of this, since it is just another payload entry for it.
	 *
	 * @see org.hibernate.qdrant.QdrantSettings#RETAIN_ORIGINAL_VECTORS
	 */
	private void useFieldNames() {
		final Set<String> vectorColumns = collectionColumns().vectorColumns();
		final QdrantVectorColumns vectorColumnsService = vectorColumnsService();
		final Set<String> originalVectorColumns =
				vectorColumnsService == null || !vectorColumnsService.isRetainOriginalVectors()
						? Set.of()
						: vectorColumnsService.getNormalizedVectorColumns( qdrantStatement.getCollection() );
		if ( qdrantStatement instanceof AbstractQdrantQuery query && query.getFields() != null ) {
			final Map<String, String> fields = new LinkedHashMap<>();
			for ( String column : query.getFields().keySet() ) {
				if ( column.equals( idColumn ) ) {
					fields.put( QdrantJsonHelper.ID_KEY, "" );
				}
				else if ( vectorColumns.contains( column ) && !originalVectorColumns.contains( column ) ) {
					fields.put( QdrantJsonHelper.VECTOR_FIELD_PREFIX + column, "" );
				}
				else {
					// Only the selected value comes from the original data. A vector search still uses the vector
					fields.put( column, "" );
				}
			}
			query.setFields( fields );
		}
		if ( qdrantStatement instanceof QdrantRecordsStatement recordsStatement && recordsStatement.getRecords() != null ) {
			for ( Map<String, QdrantValue> record : recordsStatement.getRecords() ) {
				final Map<String, QdrantValue> copy = new LinkedHashMap<>( record );
				record.clear();
				copy.forEach( (column, value) -> {
					if ( column.equals( idColumn ) ) {
						record.put( QdrantJsonHelper.ID_KEY, value );
					}
					else if ( vectorColumns.contains( column ) ) {
						record.put( QdrantJsonHelper.VECTOR_FIELD_PREFIX + column, value );
						if ( originalVectorColumns.contains( column ) ) {
							// Setting null removes the payload entry, just like it removes the vector
							record.put( column, value );
						}
					}
					else {
						record.put( column, value );
					}
				} );
			}
		}
	}

	private QdrantVectorColumns vectorColumnsService() {
		return getSessionFactory().getServiceRegistry().getService( QdrantVectorColumns.class );
	}

	/**
	 * The base translator reads the final statement from its SQL buffer,
	 * so the JSON representation of the Qdrant statement is written to it once the statement was built.
	 */
	private void finishStatement() {
		useFieldNames();
		qdrantStatement.setParameterCount( getParameterBinders().size() );
		final StringBuilder buffer = getSqlBuffer();
		buffer.setLength( 0 );
		buffer.append( QdrantJsonHelper.serializeDefinition( (QdrantStatementDefinition) qdrantStatement ) );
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
			throw new UnsupportedOperationException( "Returning columns are not supported by Qdrant" );
		}
	}

	@Override
	protected SetReturningFunctionRenderingSupport getSetReturningFunctionRenderingSupport() {
		return request -> {
			throw new UnsupportedOperationException( "Set-returning functions are not supported by Qdrant" );
		};
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Statements

	@Override
	protected void renderSelectStatement(SelectStatement statement) {
		if ( !statement.getCteStatements().isEmpty() ) {
			throw new UnsupportedOperationException( "CTEs are not supported by Qdrant" );
		}
		qdrantStatement = new QdrantGet();
		super.renderSelectStatement( statement );
		finishStatement();
	}

	@Override
	protected void renderDeleteStatementOnly(DeleteStatement statement) {
		qdrantStatement = new QdrantDelete();
		renderDeleteClause( statement );
		if ( hasNonTrivialFromClause( statement.getFromClause() ) ) {
			throw new UnsupportedOperationException( "Joins in deletes are not supported by Qdrant" );
		}
		idColumn = getPrimaryKey().getSelectionExpression();
		applyRestriction( statement.getRestriction() );
		if ( !statement.getReturningColumns().isEmpty() ) {
			throw new UnsupportedOperationException( "Returning columns in deletes are not supported by Qdrant" );
		}
		finishStatement();
	}

	@Override
	protected void renderDeleteClause(DeleteStatement statement) {
		withClause( Clause.DELETE, () -> renderDmlTargetTableExpression( statement.getTargetTable() ) );
	}

	@Override
	protected void renderUpdateStatementOnly(UpdateStatement statement) {
		qdrantStatement = new QdrantUpdate();
		renderUpdateClause( statement );
		if ( hasNonTrivialFromClause( statement.getFromClause() ) ) {
			throw new UnsupportedOperationException( "Joins in updates are not supported by Qdrant" );
		}
		idColumn = getPrimaryKey().getSelectionExpression();
		final Map<String, QdrantValue> record = records().addRecord();
		withClause( Clause.SET, () -> {
			for ( Assignment assignment : statement.getAssignments() ) {
				final List<ColumnReference> columnReferences = assignment.getAssignable().getColumnReferences();
				if ( columnReferences.size() != 1 ) {
					throw new UnsupportedOperationException( "Qdrant only supports assignments of single columns" );
				}
				final String column = columnReferences.get( 0 ).getColumnExpression();
				if ( column.equals( idColumn ) ) {
					throw new UnsupportedOperationException( "Qdrant does not support updating the id of a record" );
				}
				record.put( column, renderValue( assignment.getAssignedValue() ) );
			}
		} );
		applyRestriction( statement.getRestriction() );
		if ( !statement.getReturningColumns().isEmpty() ) {
			throw new UnsupportedOperationException( "Returning columns in updates are not supported by Qdrant" );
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
			throw new UnsupportedOperationException( "Conflict clauses are not supported by Qdrant" );
		}
		if ( statement.getSourceSelectStatement() != null ) {
			throw new UnsupportedOperationException( "Insert-select statements are not supported by Qdrant" );
		}
		withClause( Clause.INSERT, () -> {
			qdrantStatement = new QdrantAdd();
			final LegacyMutationTarget<?> mutationTarget = (LegacyMutationTarget<?>) statement.getMutationTarget();
			qdrantStatement.setCollection( mutationTarget.getIdentifierTableName() );
			idColumn = getPrimaryKey().getSelectionExpression();
			registerAffectedTable( statement.getTargetTable() );

			withClause( Clause.VALUES, () -> {
				final List<ColumnReference> targetColumns = statement.getTargetColumns();
				for ( Values values : statement.getValuesList() ) {
					final Map<String, QdrantValue> record = records().addRecord();
					final List<Expression> expressions = values.getExpressions();
					for ( int i = 0; i < expressions.size(); i++ ) {
						record.put( targetColumns.get( i ).getColumnExpression(), renderValue( expressions.get( i ) ) );
					}
				}
			} );
		} );
		finishStatement();
	}

	/**
	 * The columns of a collection that need special treatment.
	 *
	 * @param vectorColumns The vector columns, which are mapped to named vectors
	 * @param columns All known columns
	 * @param nullableColumns The columns that can be null
	 */
	private record CollectionColumns(
			Set<String> vectorColumns,
			Set<String> columns,
			Set<String> nullableColumns) {
	}

	private CollectionColumns collectionColumns;
	private String idColumn;
	private String collectionColumnsOwner;

	/**
	 * Determines the columns of the collection of the current statement from the entities that are mapped to it.
	 */
	private CollectionColumns collectionColumns() {
		final String collection = qdrantStatement.getCollection();
		if ( collectionColumns != null && Objects.equals( collection, collectionColumnsOwner ) ) {
			return collectionColumns;
		}
		final Set<String> vectorColumns = new TreeSet<>();
		final Set<String> columns = new HashSet<>();
		final Set<String> nullableColumns = new TreeSet<>();
		final SelectableConsumer consumer = (index, selectable) -> {
			if ( selectable.isFormula() || !selectable.getContainingTableExpression().equals( collection ) ) {
				return;
			}
			final String column = selectable.getSelectionExpression();
			columns.add( column );
			if ( selectable.isNullable() ) {
				nullableColumns.add( column );
			}
			if ( isVector( selectable.getJdbcMapping().getJdbcType().getDdlTypeCode() ) ) {
				vectorColumns.add( column );
			}
		};
		if ( collection != null ) {
			getSessionFactory().getMappingMetamodel().forEachEntityDescriptor( entityDescriptor -> {
				entityDescriptor.getIdentifierMapping().forEachSelectable( consumer );
				entityDescriptor.forEachSelectable( consumer );
			} );
		}
		collectionColumnsOwner = collection;
		collectionColumns = new CollectionColumns( vectorColumns, columns, nullableColumns );
		return collectionColumns;
	}

	public static boolean isVector(int jdbcTypeCode) {
		return switch ( jdbcTypeCode ) {
			case SqlTypes.VECTOR, SqlTypes.VECTOR_BINARY, SqlTypes.VECTOR_INT8, SqlTypes.VECTOR_FLOAT16,
				SqlTypes.VECTOR_FLOAT32, SqlTypes.VECTOR_FLOAT64, SqlTypes.SPARSE_VECTOR_INT8,
				SqlTypes.SPARSE_VECTOR_FLOAT32, SqlTypes.SPARSE_VECTOR_FLOAT64, QdrantTypes.VECTOR_UINT8 -> true;
			default -> false;
		};
	}

	@Override
	protected void renderQueryGroup(QueryGroup queryGroup) {
		throw new UnsupportedOperationException( "Set operations are not supported by Qdrant" );
	}

	@Override
	protected void renderQueryClauses(QuerySpec querySpec) {
		final Predicate havingClauseRestrictions = querySpec.getHavingClauseRestrictions();
		if ( havingClauseRestrictions != null && !havingClauseRestrictions.isEmpty() ) {
			throw new UnsupportedOperationException( "Having clause is not supported by Qdrant" );
		}
		final List<Expression> groupByClauseExpressions = querySpec.getGroupByClauseExpressions();
		if ( groupByClauseExpressions != null && !groupByClauseExpressions.isEmpty() ) {
			throw new UnsupportedOperationException( "Group by clause is not supported by Qdrant" );
		}
		renderQdrantFromClause( querySpec.getFromClause() );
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
							"Qdrant only supports ordering by vector distance in the natural order. For "
									+ kind.functionName + " " + kind.getDefaultOrder() + " is expected but got " + sortOrder );
				}
				addVectorSearch( kind, sortFunction );
			}
			else if ( sortSpecifications.size() == 1 && sortExpression.getColumnReference() != null
					&& qdrantStatement instanceof QdrantGet get ) {
				final String column = sortExpression.getColumnReference().getColumnExpression();
				if ( column.equals( idColumn ) || isVectorColumn( column ) ) {
					throw new UnsupportedOperationException( "Qdrant does not support ordering by the column: " + column );
				}
				// Qdrant requires a payload index that supports range conditions for the column
				get.setOrderBy( column );
				get.setDescending( sortSpecification.getSortOrder() == SortDirection.DESCENDING );
			}
			else {
				throw new UnsupportedOperationException(
						"Qdrant only supports ordering by a single column or by vector distance" );
			}
		}

		visitSelectClause( querySpec.getSelectClause() );
		applyRestriction( querySpec.getWhereClauseRestrictions() );
		visitOffsetFetchClause( querySpec );
		// The locking clause is rendered by the base translator after the query clauses
	}

	private void renderQdrantFromClause(FromClause fromClause) {
		if ( fromClause == null || fromClause.getRoots().isEmpty() ) {
			throw new UnsupportedOperationException( "Qdrant doesn't support an empty from clause" );
		}
		if ( fromClause.getRoots().size() > 1 ) {
			throw new UnsupportedOperationException( "Qdrant doesn't support multiple from clause items" );
		}
		final TableGroup root = fromClause.getRoots().get( 0 );
		if ( root.hasRealJoins() ) {
			throw new UnsupportedOperationException( "Qdrant doesn't support joins" );
		}
		if ( !( root.getPrimaryTableReference() instanceof NamedTableReference tableReference ) ) {
			throw new UnsupportedOperationException( "Qdrant only supports named table references" );
		}
		qdrantStatement.setCollection( tableReference.getTableId() );
		registerAffectedTable( tableReference );
	}

	@Override
	protected void renderDmlTargetTableExpression(NamedTableReference tableReference) {
		qdrantStatement.setCollection( tableReference.getTableId() );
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
			throw new UnsupportedOperationException( "Distinct clause is not supported by Qdrant" );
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
			throw new UnsupportedOperationException( "Qdrant only supports count(*) as only item in the SELECT clause" );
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
					"Only column references, vector distance functions and count(*) are supported by Qdrant in the SELECT clause" );
		}
	}

	@Override
	protected void renderOffset(Expression offsetExpression, boolean renderOffsetRowsKeyword) {
		withClause( Clause.OFFSET, () -> renderOffsetExpression( offsetExpression ) );
	}

	@Override
	protected void renderFetch(Expression fetchExpression, Expression offsetExpressionToAdd, FetchClauseType fetchClauseType) {
		if ( fetchClauseType != null && fetchClauseType != FetchClauseType.ROWS_ONLY ) {
			throw new UnsupportedOperationException( "Fetch clause " + fetchClauseType + " is not supported by Qdrant" );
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
		TAXICAB( "l1_distance", "l1" ),
		INNER_PRODUCT( "inner_product", "ip" ),
		NEGATIVE_INNER_PRODUCT( "negative_inner_product", "ip" );

		final String functionName;
		final String metric;

		DistanceFunctionKind(String functionName, String metric) {
			this.functionName = functionName;
			this.metric = metric;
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
			// Qdrant returns the nearest neighbors first, which have the highest inner product
			return this == INNER_PRODUCT ? SortDirection.DESCENDING : SortDirection.ASCENDING;
		}
	}

	private void addVectorSearch(DistanceFunctionKind kind, FunctionExpression functionExpression) {
		final ColumnReference vectorColumn;
		if ( !( functionExpression.getArguments().get( 0 ) instanceof Expression vectorExpression )
				|| ( vectorColumn = vectorExpression.getColumnReference() ) == null ) {
			throw new UnsupportedOperationException( "Vector search only works on a column in Qdrant" );
		}
		final String vectorName = vectorColumn.getColumnExpression();
		if ( !isVectorColumn( vectorName ) ) {
			throw new UnsupportedOperationException(
					"Vector search only works on a vector column in Qdrant, but got: " + vectorName );
		}
		if ( !( qdrantStatement instanceof AbstractQdrantQuery ) ) {
			throw new UnsupportedOperationException( "Vector search only works for select queries in Qdrant" );
		}
		// Qdrant computes distances with the metric that the vector was created with, so a function that expects
		// a different metric would silently produce wrong distances. The driver does not check that
		final QdrantVectorColumns vectorColumns = vectorColumnsService();
		final String metric = vectorColumns == null
				? null
				: vectorColumns.getMetric( qdrantStatement.getCollection(), vectorName );
		if ( metric != null && !metric.equals( kind.metric ) ) {
			throw new UnsupportedOperationException( "The distance function [" + kind.functionName
					+ "] requires the metric [" + kind.metric + "], but the vector column [" + vectorName
					+ "] of the table [" + qdrantStatement.getCollection() + "] uses the metric [" + metric + "]" );
		}
		final Expression vectorParameter = (Expression) functionExpression.getArguments().get( 1 );
		if ( !isParameter( vectorParameter ) ) {
			throw new UnsupportedOperationException( "Vector search requires a parameter for the query vector in Qdrant" );
		}
		final QdrantValue queryVector = renderValue( vectorParameter );
		if ( qdrantStatement instanceof QdrantQuery search ) {
			if ( !vectorName.equals( search.getUsing() ) ) {
				throw new UnsupportedOperationException( "Qdrant only supports searching a single vector per query, but got: "
						+ search.getUsing() + " and " + vectorName );
			}
			if ( !isSameParameter( search.getQueryVector(), queryVector ) ) {
				throw new UnsupportedOperationException( "Qdrant only supports a single query vector per query" );
			}
			if ( !kind.metric.equals( vectorSearchMetric ) ) {
				throw new UnsupportedOperationException(
						"Qdrant only supports a single distance metric per query, but got: "
								+ vectorSearchMetric + " and " + kind.metric );
			}
		}
		else {
			if ( qdrantStatement instanceof QdrantGet get && get.getOrderBy() != null ) {
				throw new UnsupportedOperationException(
						"Qdrant does not support ordering a vector search by anything but the vector distance" );
			}
			// The retrieval of points becomes a nearest neighbor search
			final QdrantQuery search = new QdrantQuery( query() );
			search.setQueryVector( queryVector );
			search.setUsing( vectorName );
			vectorSearchMetric = kind.metric;
			qdrantStatement = search;
		}
	}

	private boolean isSameParameter(QdrantValue existing, QdrantValue other) {
		final int existingIndex = ( (QdrantParameterValue) existing ).index();
		final int otherIndex = ( (QdrantParameterValue) other ).index();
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
		if ( !( qdrantStatement instanceof QdrantQuery search ) ) {
			throw new UnsupportedOperationException(
					"Qdrant only supports restricting the distance of a vector search" );
		}
		final String distanceFunction = search.getDistanceFunction();
		if ( distanceFunction != null && !distanceFunction.equals( kind.functionName ) ) {
			throw new UnsupportedOperationException(
					"Qdrant only supports restricting a single distance function per query, but got: "
							+ distanceFunction + " and " + kind.functionName );
		}
		search.addDistanceFilter(
				kind.functionName,
				distanceOperator( effectiveOperator ),
				renderValue( expression )
		);
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Restrictions

	/**
	 * Applies the restriction to the current statement.
	 * Top level restrictions on the id are applied as <code>ids</code>, since Qdrant can't filter by id otherwise,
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
						throw new UnsupportedOperationException( "Qdrant only supports a single restriction on the id" );
					}
					final List<QdrantValue> ids = new ArrayList<>( idValues.size() );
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
			final JsonObject filter = new JsonObject();
			filter.add( "must", conjuncts );
			filterable().setWhere( filter.toString() );
		}
	}

	/**
	 * A condition that matches no point, like a comparison with null.
	 */
	private static final String UNKNOWN_CONDITION = "{\"has_id\":[]}";
	/**
	 * A condition that matches every point.
	 */
	private static final String TRUE_CONDITION = "{\"must_not\":[" + UNKNOWN_CONDITION + "]}";

	private void appendUnknownPredicate() {
		appendSql( UNKNOWN_CONDITION );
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
		final boolean conjunction = object.has( "must" );
		if ( object.size() == 1 && ( conjunction || object.has( "should" ) ) ) {
			final JsonArray operands = new JsonArray();
			for ( JsonElement operand : object.get( conjunction ? "must" : "should" ).getAsJsonArray() ) {
				final JsonElement cleanedOperand = cleanFilter( operand );
				if ( cleanedOperand != null ) {
					operands.add( cleanedOperand );
				}
				else if ( !conjunction ) {
					throw new UnsupportedOperationException(
							"Qdrant only supports vector distance restrictions that must always hold, but found one within a disjunction" );
				}
			}
			if ( operands.isEmpty() ) {
				return null;
			}
			else if ( operands.size() == 1 ) {
				return operands.get( 0 );
			}
			final JsonObject junction = new JsonObject();
			junction.add( conjunction ? "must" : "should", operands );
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
			// A one-to-many association without a join table is stored in the collection of the target entity
			if ( !pluralAttributeMapping.getCollectionDescriptor().isOneToMany()
					|| !( pluralAttributeMapping.getElementDescriptor() instanceof EntityCollectionPart elementPart ) ) {
				throw new UnsupportedOperationException(
						"Qdrant does not support collection tables or join tables: " + targetPart.getNavigableRole() );
			}
			entityMappingType = elementPart.getAssociatedEntityMappingType();
		}
		else {
			entityMappingType = targetPart.asEntityMappingType();
			if ( entityMappingType == null ) {
				throw new UnsupportedOperationException(
						"Qdrant does not support collection tables or join tables: " + targetPart.getNavigableRole() );
			}
		}
		final ValuedModelPart identifierMapping = entityMappingType.getIdentifierMapping();
		if ( identifierMapping.getJdbcTypeCount() != 1 ) {
			throw new UnsupportedOperationException(
					"Qdrant only supports a single column id: " + entityMappingType.getEntityName() );
		}
		return identifierMapping.getSelectable( 0 );
	}

	/**
	 * Determines the payload key for the column, which is what a filter condition refers to.
	 */
	private String filterKey(Expression expression) {
		final ColumnReference columnReference = expression == null ? null : expression.getColumnReference();
		if ( columnReference == null ) {
			throw new UnsupportedOperationException( "Qdrant only supports restrictions on columns, but got: " + expression );
		}
		final String column = columnReference.getColumnExpression();
		if ( column.equals( idColumn ) ) {
			throw new UnsupportedOperationException( "Qdrant only supports =, <> and in restrictions on the id" );
		}
		else if ( isVectorColumn( column ) ) {
			throw new UnsupportedOperationException(
					"Qdrant only supports null restrictions on a vector column, but got a restriction on: " + column );
		}
		return column;
	}

	private boolean isIdExpression(Expression expression) {
		final ColumnReference columnReference = expression == null ? null : expression.getColumnReference();
		return columnReference != null && isIdColumn( columnReference );
	}

	private boolean isVectorColumn(String column) {
		return collectionColumns().vectorColumns().contains( column );
	}

	private static JdbcParameter unwrapJdbcParameter(Expression expression) {
		if ( expression instanceof SqmParameterInterpretation interpretation ) {
			expression = interpretation.getResolvedExpression();
		}
		return expression instanceof JdbcParameter jdbcParameter ? jdbcParameter : null;
	}

	/**
	 * Whether the column of the collection of the current statement can be null.
	 */
	private boolean isNullableColumn(String column) {
		final CollectionColumns collectionColumns = collectionColumns();
		// A column that is not known is considered to be nullable
		return !collectionColumns.columns().contains( column ) || collectionColumns.nullableColumns().contains( column );
	}

	private void appendJsonString(String string) {
		appendSql( new JsonPrimitive( string ).toString() );
	}

	/**
	 * Appends a condition that tells whether the column is null.
	 */
	private void appendNullnessPredicate(String key, boolean isNull) {
		if ( !isNull ) {
			appendSql( "{\"must_not\":[" );
		}
		// Qdrant removes a payload key when it is set to null, so a null value is a key that is absent.
		// Note that Qdrant can't tell an absent key from an empty array
		appendSql( "{\"is_empty\":{\"key\":" );
		appendJsonString( key );
		appendSql( "}}" );
		if ( !isNull ) {
			appendSql( "]}" );
		}
	}

	/**
	 * Appends a condition with a negative operator like <code>not_any</code>. Such a condition also matches points
	 * that have no value for the key, which is prevented by requiring a value.
	 */
	private void appendNullRejectingPredicate(String key, Runnable predicateRenderer) {
		if ( isNullableColumn( key ) ) {
			appendSql( "{\"must\":[" );
			predicateRenderer.run();
			appendSql( COMMA_SEPARATOR );
			appendNullnessPredicate( key, false );
			appendSql( "]}" );
		}
		else {
			predicateRenderer.run();
		}
	}

	/**
	 * Appends a condition of the form <code>{"key": key, kind: {operator: operand}}</code>.
	 */
	private void appendCondition(String key, String kind, String operator, Runnable operandRenderer) {
		appendSql( "{\"key\":" );
		appendJsonString( key );
		appendSql( ",\"" );
		appendSql( kind );
		appendSql( "\":{\"" );
		appendSql( operator );
		appendSql( "\":" );
		operandRenderer.run();
		appendSql( "}}" );
	}

	/**
	 * Appends a condition that matches the points whose value for the key equals the operand.
	 * A match of Qdrant only matches integer payload values, so the equality with the value of a column
	 * that holds floating point values is a range that only consists of the operand.
	 */
	private void appendEquality(String key, boolean floatingPoint, Runnable operandRenderer) {
		if ( floatingPoint ) {
			appendSql( "{\"key\":" );
			appendJsonString( key );
			appendSql( ",\"range\":{\"gte\":" );
			operandRenderer.run();
			appendSql( ",\"lte\":" );
			operandRenderer.run();
			appendSql( "}}" );
		}
		else {
			appendMatch( key, "value", operandRenderer );
		}
	}

	/**
	 * Whether the column, or the elements of the array column, hold floating point or decimal values.
	 */
	private static boolean isFloatingPoint(Expression expression) {
		final ColumnReference columnReference = expression == null ? null : expression.getColumnReference();
		return columnReference != null && isFloatingPoint( columnReference.getJdbcMapping() );
	}

	private static boolean isFloatingPoint(JdbcMapping jdbcMapping) {
		if ( jdbcMapping == null ) {
			return false;
		}
		JdbcType jdbcType = jdbcMapping.getJdbcType();
		if ( jdbcType instanceof ArrayJdbcType arrayJdbcType ) {
			jdbcType = arrayJdbcType.getElementJdbcType();
		}
		return switch ( jdbcType.getDdlTypeCode() ) {
			case SqlTypes.FLOAT, SqlTypes.REAL, SqlTypes.DOUBLE, SqlTypes.DECIMAL, SqlTypes.NUMERIC -> true;
			default -> false;
		};
	}

	private void appendMatch(String key, String operator, Runnable operandRenderer) {
		appendCondition( key, "match", operator, operandRenderer );
	}

	/**
	 * Appends a condition on the id of a point.
	 */
	private void appendIdCondition(boolean matches, Runnable operandRenderer) {
		if ( !matches ) {
			appendSql( "{\"must_not\":[" );
		}
		appendSql( "{\"has_id\":" );
		operandRenderer.run();
		appendSql( '}' );
		if ( !matches ) {
			appendSql( "]}" );
		}
	}

	/**
	 * Renders the operand and returns its JSON, without appending it.
	 */
	private String operandJson(Expression expression) {
		final String oldBuffer = getSqlBuffer().toString();
		getSqlBuffer().setLength( 0 );
		renderOperand( expression );
		final String json = getSqlBuffer().toString();
		getSqlBuffer().setLength( 0 );
		getSqlBuffer().append( oldBuffer );
		return json;
	}

	private void renderOperandList(List<Expression> expressions) {
		appendSql( '[' );
		String separator = NO_SEPARATOR;
		for ( Expression expression : expressions ) {
			appendSql( separator );
			renderOperand( expression );
			separator = COMMA_SEPARATOR;
		}
		appendSql( ']' );
	}

	private void renderOperand(Expression expression) {
		final Expression operand = unwrapTuple( expression );
		if ( operand != null && isParameter( operand ) ) {
			operand.accept( this );
		}
		else if ( operand instanceof Literal ) {
			final Object literalValue = getLiteralValue( operand );
			// The driver takes care of the comparison with null
			appendSql( literalValue == null ? "null" : QdrantJsonHelper.toJson( toValue( literalValue ) ) );
		}
		else {
			throw new UnsupportedOperationException(
					"Qdrant only supports comparing a column with a literal or parameter, but got: " + expression );
		}
	}

	private static QdrantValue toValue(Object value) {
		if ( value == null ) {
			return new QdrantNullValue();
		}
		else if ( value instanceof Number number ) {
			return new QdrantNumberValue( number );
		}
		else if ( value instanceof Boolean bool ) {
			return new QdrantBooleanValue( bool );
		}
		else {
			return new QdrantStringValue( value.toString() );
		}
	}

	private static QdrantOperator distanceOperator(ComparisonOperator operator) {
		return switch ( operator ) {
			case EQUAL, NOT_DISTINCT_FROM -> QdrantOperator.EQ;
			case NOT_EQUAL, DISTINCT_FROM -> QdrantOperator.NE;
			case LESS_THAN -> QdrantOperator.LT;
			case LESS_THAN_OR_EQUAL -> QdrantOperator.LTE;
			case GREATER_THAN -> QdrantOperator.GT;
			case GREATER_THAN_OR_EQUAL -> QdrantOperator.GTE;
		};
	}

	private static String rangeOperator(ComparisonOperator operator) {
		return switch ( operator ) {
			case LESS_THAN -> "lt";
			case LESS_THAN_OR_EQUAL -> "lte";
			case GREATER_THAN -> "gt";
			case GREATER_THAN_OR_EQUAL -> "gte";
			default -> throw new IllegalArgumentException( "Not a range operator: " + operator );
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
			appendSql( conjunction ? "{\"must\":[" : "{\"should\":[" );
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
			final Expression operand = unwrapTuple( value );
			final boolean equality = effectiveOperator == ComparisonOperator.EQUAL
					|| effectiveOperator == ComparisonOperator.NOT_DISTINCT_FROM;
			final boolean inequality = effectiveOperator == ComparisonOperator.NOT_EQUAL
					|| effectiveOperator == ComparisonOperator.DISTINCT_FROM;
			if ( isIdExpression( column ) ) {
				if ( !equality && !inequality ) {
					throw new UnsupportedOperationException( "Qdrant only supports =, <> and in restrictions on the id" );
				}
				appendIdCondition( equality, () -> {
					appendSql( '[' );
					renderOperand( value );
					appendSql( ']' );
				} );
				return;
			}
			final String key = filterKey( column );
			final boolean nullSafe = effectiveOperator == ComparisonOperator.DISTINCT_FROM
					|| effectiveOperator == ComparisonOperator.NOT_DISTINCT_FROM;
			if ( operand instanceof Literal && getLiteralValue( operand ) == null ) {
				if ( nullSafe ) {
					appendNullnessPredicate( key, effectiveOperator == ComparisonOperator.NOT_DISTINCT_FROM );
				}
				else {
					// A comparison with null is never true
					appendUnknownPredicate();
				}
			}
			else if ( nullSafe && unwrapJdbcParameter( operand ) != null ) {
				// The value of the parameter might be null, in which case the driver lets a match condition
				// match no point, so the null-ness of the value has to be tested separately
				final String marker = operandJson( value );
				appendSql( "{\"should\":[" );
				if ( equality ) {
					appendEquality( key, isFloatingPoint( column ), () -> appendSql( marker ) );
					appendSql( ",{\"must\":[" );
					appendNullnessPredicate( key, true );
					appendSql( ",{\"" + QdrantJsonHelper.IS_NULL_KEY + "\":" + marker + "}]}" );
				}
				else {
					appendSql( "{\"must\":[" );
					appendMatch( key, "not_any", () -> appendSql( "[" + marker + "]" ) );
					appendSql( COMMA_SEPARATOR );
					appendNullnessPredicate( key, false );
					appendSql( "]},{\"must\":[" );
					appendNullnessPredicate( key, true );
					appendSql( ",{\"" + QdrantJsonHelper.IS_NOT_NULL_KEY + "\":" + marker + "}]},{\"must\":[" );
					appendNullnessPredicate( key, false );
					appendSql( ",{\"" + QdrantJsonHelper.IS_NULL_KEY + "\":" + marker + "}]}" );
				}
				appendSql( "]}" );
			}
			else if ( equality ) {
				appendEquality( key, isFloatingPoint( column ), () -> renderOperand( value ) );
			}
			else if ( inequality ) {
				final Runnable predicateRenderer = () -> appendMatch( key, "not_any", () -> {
					appendSql( '[' );
					renderOperand( value );
					appendSql( ']' );
				} );
				if ( effectiveOperator == ComparisonOperator.NOT_EQUAL ) {
					// As opposed to the distinct from operator, the not equal operator must not match null
					appendNullRejectingPredicate( key, predicateRenderer );
				}
				else {
					// A literal that is distinct from the value of the column, which null is as well
					appendSql( "{\"should\":[" );
					predicateRenderer.run();
					appendSql( COMMA_SEPARATOR );
					appendNullnessPredicate( key, true );
					appendSql( "]}" );
				}
			}
			else {
				appendCondition( key, "range", rangeOperator( effectiveOperator ), () -> renderOperand( value ) );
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
				throw new UnsupportedOperationException( "Qdrant does not support a negated between on a vector distance" );
			}
			addVectorSearch( kind, functionExpression );
			addDistanceFilter( kind, ComparisonOperator.GREATER_THAN_OR_EQUAL, betweenPredicate.getLowerBound() );
			addDistanceFilter( kind, ComparisonOperator.LESS_THAN_OR_EQUAL, betweenPredicate.getUpperBound() );
			appendSql( TRUE_CONSTANT );
			return;
		}
		final String key = filterKey( expression );
		appendSql( effectivelyNegated ? "{\"should\":[" : "{\"must\":[" );
		appendCondition( key, "range", effectivelyNegated ? "lt" : "gte", () -> renderOperand( betweenPredicate.getLowerBound() ) );
		appendSql( COMMA_SEPARATOR );
		appendCondition( key, "range", effectivelyNegated ? "gt" : "lte", () -> renderOperand( betweenPredicate.getUpperBound() ) );
		appendSql( "]}" );
	}

	@Override
	protected void renderInListPredicate(InListPredicate inListPredicate) {
		final List<Expression> listExpressions = inListPredicate.getListExpressions();
		if ( listExpressions.isEmpty() ) {
			throw new UnsupportedOperationException( "Qdrant does not support an empty in list" );
		}
		final Expression testExpression = unwrapTuple( inListPredicate.getTestExpression() );
		final boolean effectivelyNegated = inListPredicate.isNegated() != negated;
		if ( isIdExpression( testExpression ) ) {
			appendIdCondition( !effectivelyNegated, () -> renderOperandList( listExpressions ) );
			return;
		}
		final String key = filterKey( testExpression );
		if ( effectivelyNegated ) {
			appendNullRejectingPredicate( key, () -> appendMatch( key, "not_any", () -> renderOperandList( listExpressions ) ) );
		}
		else if ( isFloatingPoint( testExpression ) ) {
			// A match of Qdrant only matches integer payload values
			appendSql( "{\"should\":[" );
			String separator = NO_SEPARATOR;
			for ( Expression listExpression : listExpressions ) {
				appendSql( separator );
				appendEquality( key, true, () -> renderOperand( listExpression ) );
				separator = COMMA_SEPARATOR;
			}
			appendSql( "]}" );
		}
		else {
			appendMatch( key, "any", () -> renderOperandList( listExpressions ) );
		}
	}

	@Override
	protected void renderInArrayPredicate(InArrayPredicate inArrayPredicate) {
		// The driver expands the array that is bound to the parameter
		final Expression testExpression = unwrapTuple( inArrayPredicate.getTestExpression() );
		final Runnable operandRenderer = () -> inArrayPredicate.getArrayParameter().accept( this );
		if ( isIdExpression( testExpression ) ) {
			appendIdCondition( !negated, operandRenderer );
			return;
		}
		final String key = filterKey( testExpression );
		if ( negated ) {
			appendNullRejectingPredicate( key, () -> appendMatch( key, "not_any", operandRenderer ) );
		}
		else {
			appendMatch( key, "any", operandRenderer );
		}
	}

	@Override
	protected void renderLikePredicateExpression(LikePredicate likePredicate) {
		final String key = filterKey( likePredicate.getMatchExpression() );
		if ( !likePredicate.isCaseSensitive() ) {
			throw new UnsupportedOperationException( "Case-insensitive like is not supported by Qdrant" );
		}
		final Expression pattern = unwrapTuple( likePredicate.getPattern() );
		if ( pattern == null || !isParameter( pattern ) && !( pattern instanceof Literal ) ) {
			throw new UnsupportedOperationException( "Qdrant only supports a literal or parameter as like pattern" );
		}
		final Expression escapeCharacter = likePredicate.getEscapeCharacter();
		if ( escapeCharacter != null && !isParameter( escapeCharacter ) && !( escapeCharacter instanceof Literal ) ) {
			throw new UnsupportedOperationException(
					"Qdrant only supports a literal or parameter as like escape character" );
		}
		final boolean negatedLike = likePredicate.isNegated() != negated;
		// The driver translates the pattern to a keyword, prefix or substring match, since the pattern
		// might only be known when the statement is executed
		final Runnable predicateRenderer = () -> {
			appendSql( "{\"key\":" );
			appendJsonString( key );
			appendSql( negatedLike ? ",\"match\":{\"not_like\":" : ",\"match\":{\"like\":" );
			renderOperand( pattern );
			if ( escapeCharacter != null ) {
				appendSql( ",\"escape\":" );
				renderOperand( escapeCharacter );
			}
			appendSql( "}}" );
		};
		if ( negatedLike ) {
			appendNullRejectingPredicate( key, predicateRenderer );
		}
		else {
			predicateRenderer.run();
		}
	}

	@Override
	protected void renderNullnessPredicate(NullnessPredicate nullnessPredicate) {
		final ColumnReference columnReference = nullnessPredicate.getExpression().getColumnReference();
		final boolean isNull = nullnessPredicate.isNegated() == negated;
		if ( columnReference == null ) {
			throw new UnsupportedOperationException(
					"Qdrant only supports null predicates on columns, but got: " + nullnessPredicate.getExpression() );
		}
		final String column = columnReference.getColumnExpression();
		if ( isIdColumn( columnReference ) ) {
			// Every point has an id
			appendSql( isNull ? UNKNOWN_CONDITION : TRUE_CONDITION );
		}
		else if ( isVectorColumn( column ) ) {
			if ( isNull ) {
				appendSql( "{\"must_not\":[" );
			}
			appendSql( "{\"has_vector\":" );
			appendJsonString( column );
			appendSql( '}' );
			if ( isNull ) {
				appendSql( "]}" );
			}
		}
		else {
			appendNullnessPredicate( column, isNull );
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
			appendMatch( filterKey( expression ), "value", () -> appendSql( value ) );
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
	 * Renders a predicate on an array column, see {@link QdrantArrayContainsFunction}.
	 * A match condition on a payload key that holds an array matches if any element of the array matches.
	 */
	void renderArrayPredicate(ArrayPredicateKind kind, Expression haystack, Expression needle) {
		final String key = filterKey( haystack );
		final Runnable needleRenderer = () -> {
			if ( isValue( needle ) ) {
				renderOperand( needle );
			}
			else {
				// E.g. an array constructor
				needle.accept( this );
			}
		};
		final Runnable predicateRenderer = switch ( kind ) {
			case CONTAINS -> negated
					? () -> appendMatch( key, "not_any", () -> {
						appendSql( '[' );
						needleRenderer.run();
						appendSql( ']' );
					} )
					: () -> appendEquality( key, isFloatingPoint( haystack ), needleRenderer );
			case INCLUDES -> () -> appendMatch( key, negated ? "not_all" : "all", needleRenderer );
			case INTERSECTS -> () -> appendMatch( key, negated ? "not_any" : "any", needleRenderer );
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
	private QdrantValue renderValue(Expression expression) {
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
			return new QdrantParameterValue( lastParameterPosition - 1 );
		}
		else if ( expression instanceof ColumnWriteFragment columnWriteFragment ) {
			if ( !columnWriteFragment.getParameters().isEmpty() ) {
				throw new UnsupportedOperationException(
						"Qdrant only supports simple column write fragments, but got: " + columnWriteFragment.getFragment() );
			}
			final JdbcType jdbcType = columnWriteFragment.getSqlTypedMapping().getJdbcMapping().getJdbcType();
			final String fragment = columnWriteFragment.getFragment();
			if ( "null".equalsIgnoreCase( fragment ) ) {
				return new QdrantNullValue();
			}
			else if ( fragment.startsWith( "\"" ) ) {
				// String literals are rendered as JSON by the dialect
				return QdrantJsonHelper.parseValue( fragment );
			}
			else if ( jdbcType.isInteger() ) {
				return new QdrantNumberValue( Long.parseLong( fragment ) );
			}
			else if ( jdbcType.isNumber() ) {
				return new QdrantNumberValue( Double.parseDouble( fragment ) );
			}
			else if ( jdbcType.isString() ) {
				return new QdrantStringValue( QuotingHelper.unquoteStringLiteral( fragment ) );
			}
			else if ( "true".equals( fragment ) || "false".equals( fragment ) ) {
				return new QdrantBooleanValue( Boolean.parseBoolean( fragment ) );
			}
			else {
				throw new IllegalArgumentException( "Unsupported jdbc type for literal value rendering: " + jdbcType );
			}
		}
		else if ( expression instanceof Literal ) {
			return toValue( getLiteralValue( expression ) );
		}
		throw new UnsupportedOperationException(
				"Qdrant only supports literals and parameters as values, but got: " + expression );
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
			throw new UnsupportedOperationException( "Casts are not supported by Qdrant" );
		}
	}

	@Override
	protected void renderWrappedParameter(JdbcParameter jdbcParameter) {
		renderBoundParameter( jdbcParameter );
	}

	@Override
	protected void renderParameterAsParameter(int position, JdbcParameter jdbcParameter) {
		lastParameterPosition = position;
		appendSql( QdrantJsonHelper.toJson( new QdrantParameterValue( position - 1 ) ) );
	}

	@Override
	protected void renderColumnWriteFragment(ColumnWriteFragment columnWriteFragment) {
		if ( columnWriteFragment.getParameters().isEmpty() ) {
			super.renderColumnWriteFragment( columnWriteFragment );
		}
		else if ( columnWriteFragment.getParameters().size() > 1 || !columnWriteFragment.getFragment().equals( "?" ) ) {
			throw new UnsupportedOperationException(
					"Qdrant only supports simple column write fragments, but got: " + columnWriteFragment.getFragment() );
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
			throw new UnsupportedOperationException( "Qdrant does not support generated values" );
		}
		withClause( Clause.INSERT, () -> {
			qdrantStatement = new QdrantAdd( tableInsert.getMutatingTable().getTableName() );
			final ModelPartContainer targetPart = targetPart( tableInsert );
			idColumn = getPrimaryKey( targetPart ).getSelectionExpression();
			registerAffectedTable( tableInsert.getMutatingTable().getTableName() );

			withClause( Clause.VALUES, () -> {
				final Map<String, QdrantValue> record = records().addRecord();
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
			} );
		} );
		finishStatement();
	}

	@Override
	protected void renderStandardTableUpdate(TableUpdateStandard tableUpdate) {
		if ( tableUpdate.getWhereFragment() != null ) {
			throw new UnsupportedOperationException( "SQL restrictions are not supported for updates by Qdrant" );
		}
		else if ( tableUpdate.getNumberOfReturningColumns() > 0 ) {
			throw new UnsupportedOperationException( "Returning clause is not supported for updates by Qdrant" );
		}

		withClause( Clause.UPDATE, () -> {
			qdrantStatement = new QdrantUpdate( tableUpdate.getMutatingTable().getTableName() );
			idColumn = getPrimaryKey( targetPart( tableUpdate ) ).getSelectionExpression();
			registerAffectedTable( tableUpdate.getMutatingTable().getTableName() );

			final Map<String, QdrantValue> record = records().addRecord();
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
			throw new UnsupportedOperationException( "SQL restrictions are not supported for deletes by Qdrant" );
		}
		qdrantStatement = new QdrantDelete( tableDelete.getMutatingTable().getTableName() );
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
		final List<QdrantValue> ids = new ArrayList<>( 1 );
		final List<JsonElement> filters = new ArrayList<>();
		mutation.forEachKeyBinding( (position, columnValueBinding) ->
				addTableRestriction( columnValueBinding, ids, filters ) );
		mutation.forEachOptimisticLockBinding( (position, columnValueBinding) -> {
			if ( columnValueBinding.getColumnReference().getColumnExpression().equals( versionColumn ) ) {
				throw new UnsupportedOperationException( "Optimistic locking is not supported by Qdrant" );
			}
			addTableRestriction( columnValueBinding, ids, filters );
		} );
		if ( !ids.isEmpty() ) {
			filterable().setIds( ids );
		}
		setWhere( filters );
	}

	private void addTableRestriction(ColumnValueBinding columnValueBinding, List<QdrantValue> ids, List<JsonElement> filters) {
		final String column = columnValueBinding.getColumnReference().getColumnExpression();
		if ( !column.equals( idColumn ) && isVectorColumn( column ) ) {
			throw new UnsupportedOperationException( "Qdrant does not support restrictions on the vector column: " + column );
		}
		if ( columnValueBinding.getValueExpression() == null ) {
			if ( column.equals( idColumn ) ) {
				throw new UnsupportedOperationException( "Qdrant does not support a null restriction on the id" );
			}
			final JsonObject key = new JsonObject();
			key.addProperty( "key", column );
			final JsonObject condition = new JsonObject();
			condition.add( "is_empty", key );
			filters.add( condition );
			return;
		}
		final QdrantValue value = renderValue( columnValueBinding.getValueExpression() );
		if ( column.equals( idColumn ) ) {
			ids.add( value );
		}
		else {
			final JsonElement operand = JsonParser.parseString( QdrantJsonHelper.toJson( value ) );
			final JsonObject condition = new JsonObject();
			condition.addProperty( "key", column );
			if ( isFloatingPoint( columnValueBinding.getColumnReference().getJdbcMapping() ) ) {
				// A match of Qdrant only matches integer payload values
				final JsonObject range = new JsonObject();
				range.add( "gte", operand );
				range.add( "lte", operand );
				condition.add( "range", range );
			}
			else {
				final JsonObject match = new JsonObject();
				match.add( "value", operand );
				condition.add( "match", match );
			}
			filters.add( condition );
		}
	}

	@Override
	protected void renderCustomTableInsert(TableInsertCustomSql tableInsert) {
		throw new UnsupportedOperationException( "Custom SQL is not supported by Qdrant" );
	}

	@Override
	protected void renderCustomTableDelete(TableDeleteCustomSql tableDelete) {
		throw new UnsupportedOperationException( "Custom SQL is not supported by Qdrant" );
	}

	@Override
	protected void renderCustomTableUpdate(TableUpdateCustomSql tableUpdate) {
		throw new UnsupportedOperationException( "Custom SQL is not supported by Qdrant" );
	}

	@Override
	protected void renderOptionalTableUpdate(OptionalTableUpdate tableUpdate) {
		throw new UnsupportedOperationException( "Optional table updates are not supported by Qdrant" );
	}

	/**
	 * Creates the operation for an upsert, which is translated to the upsert operation of Qdrant.
	 */
	public MutationOperation createUpsertOperation(OptionalTableUpdate optionalTableUpdate) {
		if ( optionalTableUpdate.getNumberOfOptimisticLockBindings() > 0 ) {
			throw new UnsupportedOperationException( "Optimistic locking is not supported by Qdrant" );
		}
		return DeleteOrUpsertOperation.create( optionalTableUpdate, () -> {
			renderUpsert( optionalTableUpdate );
			return new UpsertOperation(
					optionalTableUpdate.getMutatingTable().getTableMapping(),
					optionalTableUpdate.getMutationTarget(),
					getSql(),
					// Qdrant does not report whether a record was created or updated
					new Expectation.None(),
					getParameterBinders()
			);
		} );
	}

	private void renderUpsert(OptionalTableUpdate optionalTableUpdate) {
		qdrantStatement = new QdrantUpsert( optionalTableUpdate.getMutatingTable().getTableName() );
		final ModelPartContainer targetPart = targetPart( optionalTableUpdate );
		idColumn = getPrimaryKey( targetPart ).getSelectionExpression();
		registerAffectedTable( optionalTableUpdate.getMutatingTable().getTableName() );

		final Map<String, QdrantValue> record = records().addRecord();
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
		} );
		finishStatement();
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Unsupported

	private static UnsupportedOperationException unsupported(String feature) {
		return new UnsupportedOperationException( feature + " is not supported by Qdrant" );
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
