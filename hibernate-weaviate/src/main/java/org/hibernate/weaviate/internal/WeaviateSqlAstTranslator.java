/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.internal;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;
import org.hibernate.Locking;
import org.hibernate.metamodel.mapping.SelectableConsumer;
import org.hibernate.weaviate.jdbc.WeaviateJsonHelper;
import org.hibernate.weaviate.jdbc.WeaviateBooleanValue;
import org.hibernate.weaviate.jdbc.WeaviateNullValue;
import org.hibernate.weaviate.jdbc.WeaviateNumberValue;
import org.hibernate.weaviate.jdbc.WeaviateOperator;
import org.hibernate.weaviate.jdbc.WeaviateParameterValue;
import org.hibernate.weaviate.jdbc.WeaviateStringValue;
import org.hibernate.weaviate.jdbc.WeaviateValue;
import org.hibernate.weaviate.jdbc.AbstractWeaviateDataStatement;
import org.hibernate.weaviate.jdbc.AbstractWeaviateFilterableStatement;
import org.hibernate.weaviate.jdbc.AbstractWeaviateQuery;
import org.hibernate.weaviate.jdbc.WeaviateAdd;
import org.hibernate.weaviate.jdbc.WeaviateDelete;
import org.hibernate.weaviate.jdbc.WeaviateGet;
import org.hibernate.weaviate.jdbc.WeaviateQuery;
import org.hibernate.weaviate.jdbc.WeaviateRecordsStatement;
import org.hibernate.weaviate.jdbc.WeaviateUpdate;
import org.hibernate.weaviate.jdbc.WeaviateStatementDefinition;
import org.hibernate.dialect.sql.ast.spi.AbstractSqlAstTranslator;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingSupport;
import org.hibernate.generator.Assigned;
import org.hibernate.generator.Generator;
import org.hibernate.id.ForeignGenerator;
import org.hibernate.query.IllegalQueryOperationException;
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
import org.hibernate.sql.ast.spi.query.insert.ConflictClause;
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

import jakarta.persistence.criteria.Nulls;

import static org.hibernate.weaviate.jdbc.WeaviateJsonHelper.DISTANCE_FIELD_PREFIX;

/**
 * Translates SQL AST to a {@link WeaviateStatementDefinition}.
 * <p>
 * Predicates are rendered as JSON text of a Weaviate <code>where</code> filter into the SQL buffer, which is then parsed.
 * A negated Weaviate condition also matches objects that have no value for the property, which is not what
 * a negated predicate means, so negations are pushed down to the conditions, which then require a value.
 */
public class WeaviateSqlAstTranslator<T extends JdbcOperation> extends AbstractSqlAstTranslator<T> {

	/**
	 * Rendered instead of a predicate that was applied in a different way e.g. a vector distance restriction.
	 */
	private static final String TRUE_CONSTANT = "true";

	private AbstractWeaviateDataStatement weaviateStatement;

	private AbstractWeaviateQuery query() {
		if ( weaviateStatement instanceof AbstractWeaviateQuery query ) {
			return query;
		}
		throw new UnsupportedOperationException( "Weaviate only supports this for select queries" );
	}

	private AbstractWeaviateFilterableStatement filterable() {
		if ( weaviateStatement instanceof AbstractWeaviateFilterableStatement filterable ) {
			return filterable;
		}
		throw new UnsupportedOperationException( "Weaviate does not support restrictions for this statement" );
	}

	private WeaviateRecordsStatement records() {
		return (WeaviateRecordsStatement) weaviateStatement;
	}
	private boolean negated;
	// The metric of the distance functions of the vector search of the statement
	private String vectorSearchMetric;
	private int lastParameterPosition;

	public WeaviateSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	/**
	 * The driver refers to the id of an object through a reserved name and to a named vector through a prefix,
	 * whereas every other name refers to a property. The fields need no labels, since a result is read by position.
	 */
	private void useFieldNames() {
		final Set<String> vectorColumns = collectionColumns().vectorColumns();
		if ( weaviateStatement instanceof AbstractWeaviateQuery query && query.getFields() != null ) {
			final Map<String, String> fields = new LinkedHashMap<>();
			for ( String column : query.getFields().keySet() ) {
				fields.put( fieldName( column, vectorColumns ), "" );
			}
			query.setFields( fields );
		}
		if ( weaviateStatement instanceof WeaviateRecordsStatement recordsStatement && recordsStatement.getRecords() != null ) {
			for ( Map<String, WeaviateValue> record : recordsStatement.getRecords() ) {
				final Map<String, WeaviateValue> copy = new LinkedHashMap<>( record );
				record.clear();
				copy.forEach( (column, value) -> record.put( fieldName( column, vectorColumns ), value ) );
			}
		}
	}

	private String fieldName(String column, Set<String> vectorColumns) {
		if ( column.equals( idColumn ) ) {
			return WeaviateJsonHelper.ID_KEY;
		}
		else if ( vectorColumns.contains( column ) ) {
			return WeaviateJsonHelper.VECTOR_FIELD_PREFIX + column;
		}
		return column;
	}

	private WeaviateVectorColumns vectorColumnsService() {
		return getSessionFactory().getServiceRegistry().getService( WeaviateVectorColumns.class );
	}

	/**
	 * The base translator reads the final statement from its SQL buffer,
	 * so the JSON representation of the Weaviate statement is written to it once the statement was built.
	 */
	private void finishStatement() {
		useFieldNames();
		weaviateStatement.setParameterCount( getParameterBinders().size() );
		final StringBuilder buffer = getSqlBuffer();
		buffer.setLength( 0 );
		buffer.append( WeaviateJsonHelper.serializeDefinition( (WeaviateStatementDefinition) weaviateStatement ) );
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
			throw new UnsupportedOperationException( "Returning columns are not supported by Weaviate" );
		}
	}

	@Override
	protected SetReturningFunctionRenderingSupport getSetReturningFunctionRenderingSupport() {
		return request -> {
			throw new UnsupportedOperationException( "Set-returning functions are not supported by Weaviate" );
		};
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Statements

	@Override
	protected void renderSelectStatement(SelectStatement statement) {
		if ( !statement.getCteStatements().isEmpty() ) {
			throw new UnsupportedOperationException( "CTEs are not supported by Weaviate" );
		}
		weaviateStatement = new WeaviateGet();
		super.renderSelectStatement( statement );
		finishStatement();
	}

	@Override
	protected void renderDeleteStatementOnly(DeleteStatement statement) {
		weaviateStatement = new WeaviateDelete();
		renderDeleteClause( statement );
		if ( hasNonTrivialFromClause( statement.getFromClause() ) ) {
			throw new UnsupportedOperationException( "Joins in deletes are not supported by Weaviate" );
		}
		idColumn = getPrimaryKey().getSelectionExpression();
		applyRestriction( statement.getRestriction() );
		if ( !statement.getReturningColumns().isEmpty() ) {
			throw new UnsupportedOperationException( "Returning columns in deletes are not supported by Weaviate" );
		}
		finishStatement();
	}

	@Override
	protected void renderDeleteClause(DeleteStatement statement) {
		withClause( Clause.DELETE, () -> renderDmlTargetTableExpression( statement.getTargetTable() ) );
	}

	@Override
	protected void renderUpdateStatementOnly(UpdateStatement statement) {
		weaviateStatement = new WeaviateUpdate();
		renderUpdateClause( statement );
		if ( hasNonTrivialFromClause( statement.getFromClause() ) ) {
			throw new UnsupportedOperationException( "Joins in updates are not supported by Weaviate" );
		}
		idColumn = getPrimaryKey().getSelectionExpression();
		final Map<String, WeaviateValue> record = records().addRecord();
		withClause( Clause.SET, () -> {
			for ( Assignment assignment : statement.getAssignments() ) {
				final List<ColumnReference> columnReferences = assignment.getAssignable().getColumnReferences();
				if ( columnReferences.size() != 1 ) {
					throw new UnsupportedOperationException( "Weaviate only supports assignments of single columns" );
				}
				final String column = columnReferences.get( 0 ).getColumnExpression();
				if ( column.equals( idColumn ) ) {
					throw new UnsupportedOperationException( "Weaviate does not support updating the id of a record" );
				}
				record.put( column, renderValue( assignment.getAssignedValue() ) );
			}
		} );
		applyRestriction( statement.getRestriction() );
		if ( !statement.getReturningColumns().isEmpty() ) {
			throw new UnsupportedOperationException( "Returning columns in updates are not supported by Weaviate" );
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
	protected InsertConflictRenderingSupport getInsertConflictRenderingSupport() {
		return request -> switch ( request.action() ) {
			case NONE -> new InsertConflictRenderingPlan.None();
			// An upsert replaces the object with the same id, and the driver can ignore an object that exists
			case DO_UPDATE, DO_NOTHING -> {
				if ( request.constraintName() != null || request.predicate() != null ) {
					throw new IllegalQueryOperationException(
							"Insert conflict clause with constraint name or predicate is not supported by Weaviate" );
				}
				yield new InsertConflictRenderingPlan.Standard();
			}
		};
	}

	@Override
	protected void renderInsertStatement(InsertSelectStatement statement, InsertConflictRenderingPlan conflictPlan) {
		final ConflictClause conflictClause = statement.getConflictClause();
		if ( conflictClause != null ) {
			// The only conflict that Weaviate knows is that of the id. Updating on conflict is an upsert,
			// which replaces the whole object, and doing nothing is up to the driver
			final List<String> constraintColumnNames = conflictClause.getConstraintColumnNames();
			if ( conflictClause.getConstraintName() != null
					|| conflictClause.getPredicate() != null
					|| !constraintColumnNames.isEmpty() && !( constraintColumnNames.size() == 1
							&& constraintColumnNames.get( 0 ).equals( getPrimaryKey().getSelectionExpression() ) ) ) {
				throw new IllegalQueryOperationException(
						"Weaviate only supports insert conflict clauses on conflict of the primary key" );
			}
		}
		if ( statement.getSourceSelectStatement() != null ) {
			throw new UnsupportedOperationException( "Insert-select statements are not supported by Weaviate" );
		}
		withClause( Clause.INSERT, () -> {
			final WeaviateAdd add = new WeaviateAdd();
			if ( conflictClause != null ) {
				add.setMode( conflictClause.isDoUpdate() ? WeaviateAdd.Mode.UPSERT : WeaviateAdd.Mode.INSERT_IF_ABSENT );
			}
			weaviateStatement = add;
			final LegacyMutationTarget<?> mutationTarget = (LegacyMutationTarget<?>) statement.getMutationTarget();
			weaviateStatement.setCollection( mutationTarget.getIdentifierTableName() );
			idColumn = getPrimaryKey().getSelectionExpression();
			registerAffectedTable( statement.getTargetTable() );

			withClause( Clause.VALUES, () -> {
				final List<ColumnReference> targetColumns = statement.getTargetColumns();
				for ( Values values : statement.getValuesList() ) {
					final Map<String, WeaviateValue> record = records().addRecord();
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
		final String collection = weaviateStatement.getCollection();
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
				if ( entityDescriptor.getDiscriminatorMapping() != null
						&& entityDescriptor.getDiscriminatorMapping().hasPhysicalColumn() ) {
					entityDescriptor.getDiscriminatorMapping().forEachSelectable( consumer );
				}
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
				SqlTypes.SPARSE_VECTOR_FLOAT32, SqlTypes.SPARSE_VECTOR_FLOAT64 -> true;
			default -> false;
		};
	}

	@Override
	protected void renderQueryGroup(QueryGroup queryGroup) {
		throw new UnsupportedOperationException( "Set operations are not supported by Weaviate" );
	}

	@Override
	protected void renderQueryClauses(QuerySpec querySpec) {
		final Predicate havingClauseRestrictions = querySpec.getHavingClauseRestrictions();
		if ( havingClauseRestrictions != null && !havingClauseRestrictions.isEmpty() ) {
			throw new UnsupportedOperationException( "Having clause is not supported by Weaviate" );
		}
		final List<Expression> groupByClauseExpressions = querySpec.getGroupByClauseExpressions();
		if ( groupByClauseExpressions != null && !groupByClauseExpressions.isEmpty() ) {
			throw new UnsupportedOperationException( "Group by clause is not supported by Weaviate" );
		}
		renderWeaviateFromClause( querySpec.getFromClause() );
		idColumn = getPrimaryKey().getSelectionExpression();

		final List<SortSpecification> sortSpecifications = querySpec.getSortSpecifications();
		if ( sortSpecifications != null && !sortSpecifications.isEmpty() ) {
			final SortSpecification firstSortSpecification = sortSpecifications.get( 0 );
			final Expression firstSortExpression = resolveAliasedExpression( firstSortSpecification.getSortExpression() );
			final DistanceFunctionKind kind;
			if ( sortSpecifications.size() == 1
					&& firstSortExpression instanceof FunctionExpression sortFunction
					&& ( kind = DistanceFunctionKind.of( sortFunction ) ) != null ) {
				final SortDirection sortOrder = firstSortSpecification.getSortOrder() == null
						? SortDirection.ASCENDING
						: firstSortSpecification.getSortOrder();
				if ( kind.getDefaultOrder() != sortOrder ) {
					throw new UnsupportedOperationException(
							"Weaviate only supports ordering by vector distance in the natural order. For "
									+ kind.functionName + " " + kind.getDefaultOrder() + " is expected but got " + sortOrder );
				}
				addVectorSearch( kind, sortFunction );
			}
			else if ( weaviateStatement instanceof WeaviateGet get ) {
				for ( SortSpecification sortSpecification : sortSpecifications ) {
					final Expression sortExpression = resolveAliasedExpression( sortSpecification.getSortExpression() );
					if ( sortExpression.getColumnReference() == null ) {
						throw new UnsupportedOperationException(
								"Weaviate only supports ordering by columns or by vector distance alone" );
					}
					final String column = sortExpression.getColumnReference().getColumnExpression();
					if ( isVectorColumn( column ) ) {
						throw new UnsupportedOperationException( "Weaviate does not support ordering by the vector column: " + column );
					}
					final boolean descending = sortSpecification.getSortOrder() == SortDirection.DESCENDING;
					// Weaviate sorts an object without a value before all others in ascending order
					final Nulls nullPrecedence = sortSpecification.getNullPrecedence();
					if ( nullPrecedence != null && nullPrecedence != Nulls.NONE
							&& nullPrecedence != ( descending ? Nulls.LAST : Nulls.FIRST ) ) {
						throw new UnsupportedOperationException( "Weaviate only supports nulls first for ascending "
								+ "and nulls last for descending order, but got: " + nullPrecedence );
					}
					get.addOrderBy( column.equals( idColumn ) ? WeaviateJsonHelper.ID_KEY : column, descending );
				}
			}
			else {
				throw new UnsupportedOperationException(
						"Weaviate only supports ordering by columns or by vector distance alone" );
			}
		}

		visitSelectClause( querySpec.getSelectClause() );
		applyRestriction( querySpec.getWhereClauseRestrictions() );
		visitOffsetFetchClause( querySpec );
		// The locking clause is rendered by the base translator after the query clauses
	}

	private void renderWeaviateFromClause(FromClause fromClause) {
		if ( fromClause == null || fromClause.getRoots().isEmpty() ) {
			throw new UnsupportedOperationException( "Weaviate doesn't support an empty from clause" );
		}
		if ( fromClause.getRoots().size() > 1 ) {
			throw new UnsupportedOperationException( "Weaviate doesn't support multiple from clause items" );
		}
		final TableGroup root = fromClause.getRoots().get( 0 );
		if ( root.hasRealJoins() ) {
			throw new UnsupportedOperationException( "Weaviate doesn't support joins" );
		}
		if ( !( root.getPrimaryTableReference() instanceof NamedTableReference tableReference ) ) {
			throw new UnsupportedOperationException( "Weaviate only supports named table references" );
		}
		weaviateStatement.setCollection( tableReference.getTableId() );
		registerAffectedTable( tableReference );
	}

	@Override
	protected void renderDmlTargetTableExpression(NamedTableReference tableReference) {
		weaviateStatement.setCollection( tableReference.getTableId() );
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
			throw new UnsupportedOperationException( "Distinct clause is not supported by Weaviate" );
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
			throw new UnsupportedOperationException( "Weaviate only supports count(*) as only item in the SELECT clause" );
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
					"Only column references, vector distance functions and count(*) are supported by Weaviate in the SELECT clause" );
		}
	}

	@Override
	protected void renderOffset(Expression offsetExpression, boolean renderOffsetRowsKeyword) {
		withClause( Clause.OFFSET, () -> renderOffsetExpression( offsetExpression ) );
	}

	@Override
	protected void renderFetch(Expression fetchExpression, Expression offsetExpressionToAdd, FetchClauseType fetchClauseType) {
		if ( fetchClauseType != null && fetchClauseType != FetchClauseType.ROWS_ONLY ) {
			throw new UnsupportedOperationException( "Fetch clause " + fetchClauseType + " is not supported by Weaviate" );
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
		NEGATIVE_INNER_PRODUCT( "negative_inner_product", "ip" ),
		HAMMING( "hamming_distance", "hamming" );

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
			// Weaviate returns the nearest neighbors first, which have the highest inner product
			return this == INNER_PRODUCT ? SortDirection.DESCENDING : SortDirection.ASCENDING;
		}
	}

	private void addVectorSearch(DistanceFunctionKind kind, FunctionExpression functionExpression) {
		final ColumnReference vectorColumn;
		if ( !( functionExpression.getArguments().get( 0 ) instanceof Expression vectorExpression )
				|| ( vectorColumn = vectorExpression.getColumnReference() ) == null ) {
			throw new UnsupportedOperationException( "Vector search only works on a column in Weaviate" );
		}
		final String vectorName = vectorColumn.getColumnExpression();
		if ( !isVectorColumn( vectorName ) ) {
			throw new UnsupportedOperationException(
					"Vector search only works on a vector column in Weaviate, but got: " + vectorName );
		}
		if ( !( weaviateStatement instanceof AbstractWeaviateQuery ) ) {
			throw new UnsupportedOperationException( "Vector search only works for select queries in Weaviate" );
		}
		// Weaviate computes distances with the metric that the vector was created with, so a function that expects
		// a different metric would silently produce wrong distances. The driver does not check that
		final WeaviateVectorColumns vectorColumns = vectorColumnsService();
		final String metric = vectorColumns == null
				? null
				: vectorColumns.getMetric( weaviateStatement.getCollection(), vectorName );
		if ( metric != null && !metric.equals( kind.metric ) ) {
			throw new UnsupportedOperationException( "The distance function [" + kind.functionName
					+ "] requires the metric [" + kind.metric + "], but the vector column [" + vectorName
					+ "] of the table [" + weaviateStatement.getCollection() + "] uses the metric [" + metric + "]" );
		}
		final Expression vectorParameter = (Expression) functionExpression.getArguments().get( 1 );
		if ( !isParameter( vectorParameter ) ) {
			throw new UnsupportedOperationException( "Vector search requires a parameter for the query vector in Weaviate" );
		}
		final WeaviateValue queryVector = renderValue( vectorParameter );
		if ( weaviateStatement instanceof WeaviateQuery search ) {
			if ( !vectorName.equals( search.getUsing() ) ) {
				throw new UnsupportedOperationException( "Weaviate only supports searching a single vector per query, but got: "
						+ search.getUsing() + " and " + vectorName );
			}
			if ( !isSameParameter( search.getQueryVector(), queryVector ) ) {
				throw new UnsupportedOperationException( "Weaviate only supports a single query vector per query" );
			}
			if ( !kind.metric.equals( vectorSearchMetric ) ) {
				throw new UnsupportedOperationException(
						"Weaviate only supports a single distance metric per query, but got: "
								+ vectorSearchMetric + " and " + kind.metric );
			}
		}
		else {
			if ( weaviateStatement instanceof WeaviateGet get && get.getOrderBy() != null && !get.getOrderBy().isEmpty() ) {
				throw new UnsupportedOperationException(
						"Weaviate does not support ordering a vector search by anything but the vector distance" );
			}
			// The retrieval of objects becomes a nearest neighbor search
			final WeaviateQuery search = new WeaviateQuery( query() );
			search.setQueryVector( queryVector );
			search.setUsing( vectorName );
			vectorSearchMetric = kind.metric;
			weaviateStatement = search;
		}
	}

	private boolean isSameParameter(WeaviateValue existing, WeaviateValue other) {
		final int existingIndex = ( (WeaviateParameterValue) existing ).index();
		final int otherIndex = ( (WeaviateParameterValue) other ).index();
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
		if ( !( weaviateStatement instanceof WeaviateQuery search ) ) {
			throw new UnsupportedOperationException(
					"Weaviate only supports restricting the distance of a vector search" );
		}
		final String distanceFunction = search.getDistanceFunction();
		if ( distanceFunction != null && !distanceFunction.equals( kind.functionName ) ) {
			throw new UnsupportedOperationException(
					"Weaviate only supports restricting a single distance function per query, but got: "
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
	 * Top level restrictions on the id are applied as <code>ids</code>, which lets the driver fetch an object by id,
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
						throw new UnsupportedOperationException( "Weaviate only supports a single restriction on the id" );
					}
					final List<WeaviateValue> ids = new ArrayList<>( idValues.size() );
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
			filter.addProperty( "operator", "And" );
			filter.add( "operands", conjuncts );
			filterable().setWhere( filter.toString() );
		}
	}

	/**
	 * A condition that matches no object, like a comparison with null.
	 */
	private static final String UNKNOWN_CONDITION =
			"{\"" + WeaviateJsonHelper.IS_NOT_NULL_KEY + "\":{\"" + WeaviateJsonHelper.NULL_KEY + "\":true}}";
	/**
	 * A condition that matches every object.
	 */
	private static final String TRUE_CONDITION =
			"{\"" + WeaviateJsonHelper.IS_NULL_KEY + "\":{\"" + WeaviateJsonHelper.NULL_KEY + "\":true}}";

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
		final String operator = object.get( "operator" ) instanceof JsonPrimitive primitive ? primitive.getAsString() : null;
		final boolean conjunction = "And".equals( operator );
		if ( ( conjunction || "Or".equals( operator ) ) && object.get( "operands" ) instanceof JsonArray junctionOperands ) {
			final JsonArray operands = new JsonArray();
			for ( JsonElement operand : junctionOperands ) {
				final JsonElement cleanedOperand = cleanFilter( operand );
				if ( cleanedOperand != null ) {
					operands.add( cleanedOperand );
				}
				else if ( !conjunction ) {
					throw new UnsupportedOperationException(
							"Weaviate only supports vector distance restrictions that must always hold, but found one within a disjunction" );
				}
			}
			if ( operands.isEmpty() ) {
				return null;
			}
			else if ( operands.size() == 1 ) {
				return operands.get( 0 );
			}
			final JsonObject junction = new JsonObject();
			junction.addProperty( "operator", operator );
			junction.add( "operands", operands );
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
						"Weaviate does not support collection tables or join tables: " + targetPart.getNavigableRole() );
			}
			entityMappingType = elementPart.getAssociatedEntityMappingType();
		}
		else {
			entityMappingType = targetPart.asEntityMappingType();
			if ( entityMappingType == null ) {
				throw new UnsupportedOperationException(
						"Weaviate does not support collection tables or join tables: " + targetPart.getNavigableRole() );
			}
		}
		final ValuedModelPart identifierMapping = entityMappingType.getIdentifierMapping();
		if ( identifierMapping.getJdbcTypeCount() != 1 ) {
			throw new UnsupportedOperationException(
					"Weaviate only supports a single column id: " + entityMappingType.getEntityName() );
		}
		return identifierMapping.getSelectable( 0 );
	}

	/**
	 * The path of the id of an object in a filter condition.
	 */
	private static final String ID_PATH = "id";

	/**
	 * Determines the path for the column, which is what a filter condition refers to.
	 */
	private String filterPath(Expression expression) {
		final ColumnReference columnReference = expression == null ? null : expression.getColumnReference();
		if ( columnReference == null ) {
			throw new UnsupportedOperationException( "Weaviate only supports restrictions on columns, but got: " + expression );
		}
		final String column = columnReference.getColumnExpression();
		if ( column.equals( idColumn ) ) {
			return ID_PATH;
		}
		else if ( isVectorColumn( column ) ) {
			throw new UnsupportedOperationException(
					"Weaviate does not support restrictions on a vector column, but got a restriction on: " + column );
		}
		return column;
	}

	/**
	 * The kinds of values that a column holds, which determine the kind of value of a filter condition.
	 */
	private enum ValueKind {
		TEXT( "valueText" ),
		UUID( "valueText" ),
		INT( "valueInt" ),
		NUMBER( "valueNumber" ),
		BOOLEAN( "valueBoolean" ),
		DATE( "valueDate" ),
		// Weaviate can't filter by binary data
		BINARY( null );

		final String valueKey;

		ValueKind(String valueKey) {
			this.valueKey = valueKey;
		}
	}

	/**
	 * Determines the kind of value that the column, or the elements of the array column, hold.
	 */
	private ValueKind valueKind(Expression expression) {
		final ColumnReference columnReference = expression == null ? null : expression.getColumnReference();
		if ( columnReference == null ) {
			return ValueKind.TEXT;
		}
		return columnReference.getColumnExpression().equals( idColumn )
				? ValueKind.UUID
				: valueKind( columnReference.getJdbcMapping() );
	}

	private static ValueKind valueKind(JdbcMapping jdbcMapping) {
		if ( jdbcMapping == null ) {
			return ValueKind.TEXT;
		}
		JdbcType jdbcType = jdbcMapping.getJdbcType();
		if ( jdbcType instanceof ArrayJdbcType arrayJdbcType ) {
			jdbcType = arrayJdbcType.getElementJdbcType();
		}
		if ( jdbcType.getDefaultSqlTypeCode() == SqlTypes.UUID ) {
			return ValueKind.UUID;
		}
		return switch ( jdbcType.getDdlTypeCode() ) {
			case SqlTypes.BOOLEAN, SqlTypes.BIT -> ValueKind.BOOLEAN;
			case SqlTypes.TINYINT, SqlTypes.SMALLINT, SqlTypes.INTEGER, SqlTypes.BIGINT -> ValueKind.INT;
			case SqlTypes.FLOAT, SqlTypes.REAL, SqlTypes.DOUBLE, SqlTypes.DECIMAL, SqlTypes.NUMERIC -> ValueKind.NUMBER;
			case SqlTypes.DATE, SqlTypes.TIME, SqlTypes.TIME_WITH_TIMEZONE, SqlTypes.TIME_UTC, SqlTypes.TIMESTAMP,
					SqlTypes.TIMESTAMP_UTC, SqlTypes.TIMESTAMP_WITH_TIMEZONE -> ValueKind.DATE;
			case SqlTypes.BINARY, SqlTypes.VARBINARY, SqlTypes.LONGVARBINARY, SqlTypes.LONG32VARBINARY,
					SqlTypes.BLOB -> ValueKind.BINARY;
			default -> ValueKind.TEXT;
		};
	}

	private static boolean isArray(Expression expression) {
		final ColumnReference columnReference = expression == null ? null : expression.getColumnReference();
		return columnReference != null && columnReference.getJdbcMapping() != null
				&& columnReference.getJdbcMapping().getJdbcType() instanceof ArrayJdbcType;
	}

	/**
	 * A column of a filter condition.
	 *
	 * @param path The path that a condition refers to
	 * @param valueKind The kind of value that the column holds
	 * @param text Whether the column holds a single text, for which Weaviate considers an empty text to be null
	 */
	private record FilterColumn(String path, ValueKind valueKind, boolean text) {

		String valueKey() {
			if ( valueKind.valueKey == null ) {
				throw new UnsupportedOperationException( "Weaviate does not support restrictions on binary data, but got a restriction on: " + path );
			}
			return valueKind.valueKey;
		}

		boolean isId() {
			return path.equals( ID_PATH );
		}
	}

	private FilterColumn filterColumn(Expression expression) {
		final String path = filterPath( expression );
		final ValueKind valueKind = valueKind( expression );
		return new FilterColumn( path, valueKind, valueKind == ValueKind.TEXT && !isArray( expression ) );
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
	 * Appends a condition of the form <code>{"path": [path], "operator": operator, valueKey: operand}</code>.
	 */
	private void appendCondition(String path, String operator, String valueKey, Runnable operandRenderer) {
		appendSql( "{\"path\":[" );
		appendJsonString( path );
		appendSql( "],\"operator\":\"" );
		appendSql( operator );
		appendSql( "\",\"" );
		appendSql( valueKey );
		appendSql( "\":" );
		operandRenderer.run();
		appendSql( '}' );
	}

	private void appendCondition(FilterColumn column, String operator, Runnable operandRenderer) {
		appendCondition( column.path(), operator, column.valueKey(), operandRenderer );
	}

	/**
	 * Appends a condition that tells whether the column is null.
	 */
	private void appendNullnessPredicate(FilterColumn column, boolean isNull) {
		if ( column.isId() ) {
			// Every object has an id
			appendSql( isNull ? UNKNOWN_CONDITION : TRUE_CONDITION );
		}
		else if ( column.text() ) {
			// Weaviate does not store null, so a null value is a property that is absent, but it also considers
			// an empty text to be null, which has to be told apart
			appendSql( isNull ? "{\"operator\":\"And\",\"operands\":[" : "{\"operator\":\"Or\",\"operands\":[" );
			appendCondition( column.path(), "IsNull", "valueBoolean", () -> appendSql( isNull ) );
			appendSql( COMMA_SEPARATOR );
			appendCondition( column.path(), isNull ? "NotEqual" : "Equal", "valueText", () -> appendSql( "\"\"" ) );
			appendSql( "]}" );
		}
		else {
			// Note that Weaviate can't tell a property that is absent from an empty array
			appendCondition( column.path(), "IsNull", "valueBoolean", () -> appendSql( isNull ) );
		}
	}

	/**
	 * Appends a condition with a negative operator like <code>NotEqual</code>. Such a condition also matches objects
	 * that have no value for the property, which is prevented by requiring a value.
	 */
	private void appendNullRejectingPredicate(FilterColumn column, Runnable predicateRenderer) {
		if ( !column.isId() && isNullableColumn( column.path() ) ) {
			appendSql( "{\"operator\":\"And\",\"operands\":[" );
			predicateRenderer.run();
			appendSql( COMMA_SEPARATOR );
			appendNullnessPredicate( column, false );
			appendSql( "]}" );
		}
		else {
			predicateRenderer.run();
		}
	}

	/**
	 * Appends the negation of a condition.
	 */
	private void appendNegation(Runnable predicateRenderer) {
		appendSql( "{\"operator\":\"Not\",\"operands\":[" );
		predicateRenderer.run();
		appendSql( "]}" );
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
			appendSql( literalValue == null ? "null" : WeaviateJsonHelper.toJson( toValue( literalValue ) ) );
		}
		else {
			throw new UnsupportedOperationException(
					"Weaviate only supports comparing a column with a literal or parameter, but got: " + expression );
		}
	}

	private static WeaviateValue toValue(Object value) {
		if ( value == null ) {
			return new WeaviateNullValue();
		}
		else if ( value instanceof Number number ) {
			return new WeaviateNumberValue( number );
		}
		else if ( value instanceof Boolean bool ) {
			return new WeaviateBooleanValue( bool );
		}
		else {
			return new WeaviateStringValue( value.toString() );
		}
	}

	private static WeaviateOperator distanceOperator(ComparisonOperator operator) {
		return switch ( operator ) {
			case EQUAL, NOT_DISTINCT_FROM -> WeaviateOperator.EQ;
			case NOT_EQUAL, DISTINCT_FROM -> WeaviateOperator.NE;
			case LESS_THAN -> WeaviateOperator.LT;
			case LESS_THAN_OR_EQUAL -> WeaviateOperator.LTE;
			case GREATER_THAN -> WeaviateOperator.GT;
			case GREATER_THAN_OR_EQUAL -> WeaviateOperator.GTE;
		};
	}

	private static String rangeOperator(ComparisonOperator operator) {
		return switch ( operator ) {
			case LESS_THAN -> "LessThan";
			case LESS_THAN_OR_EQUAL -> "LessThanEqual";
			case GREATER_THAN -> "GreaterThan";
			case GREATER_THAN_OR_EQUAL -> "GreaterThanEqual";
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
			appendSql( conjunction ? "{\"operator\":\"And\",\"operands\":[" : "{\"operator\":\"Or\",\"operands\":[" );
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
			final FilterColumn filterColumn = filterColumn( column );
			final boolean nullSafe = effectiveOperator == ComparisonOperator.DISTINCT_FROM
					|| effectiveOperator == ComparisonOperator.NOT_DISTINCT_FROM;
			if ( operand instanceof Literal && getLiteralValue( operand ) == null ) {
				if ( nullSafe ) {
					appendNullnessPredicate( filterColumn, effectiveOperator == ComparisonOperator.NOT_DISTINCT_FROM );
				}
				else {
					// A comparison with null is never true
					appendUnknownPredicate();
				}
			}
			else if ( nullSafe && unwrapJdbcParameter( operand ) != null ) {
				// The value of the parameter might be null, in which case the driver lets a comparison
				// match no object, so the null-ness of the value has to be tested separately
				final String marker = operandJson( value );
				appendSql( "{\"operator\":\"Or\",\"operands\":[" );
				if ( equality ) {
					appendCondition( filterColumn, "Equal", () -> appendSql( marker ) );
					appendSql( ",{\"operator\":\"And\",\"operands\":[" );
					appendNullnessPredicate( filterColumn, true );
					appendSql( ",{\"" + WeaviateJsonHelper.IS_NULL_KEY + "\":" + marker + "}]}" );
				}
				else {
					appendSql( "{\"operator\":\"And\",\"operands\":[" );
					appendCondition( filterColumn, "NotEqual", () -> appendSql( marker ) );
					appendSql( COMMA_SEPARATOR );
					appendNullnessPredicate( filterColumn, false );
					appendSql( "]},{\"operator\":\"And\",\"operands\":[" );
					appendNullnessPredicate( filterColumn, true );
					appendSql( ",{\"" + WeaviateJsonHelper.IS_NOT_NULL_KEY + "\":" + marker + "}]},{\"operator\":\"And\",\"operands\":[" );
					appendNullnessPredicate( filterColumn, false );
					appendSql( ",{\"" + WeaviateJsonHelper.IS_NULL_KEY + "\":" + marker + "}]}" );
				}
				appendSql( "]}" );
			}
			else if ( equality ) {
				appendCondition( filterColumn, "Equal", () -> renderOperand( value ) );
			}
			else if ( inequality ) {
				final Runnable predicateRenderer = () -> appendCondition( filterColumn, "NotEqual", () -> renderOperand( value ) );
				if ( effectiveOperator == ComparisonOperator.NOT_EQUAL ) {
					// As opposed to the distinct from operator, the not equal operator must not match null
					appendNullRejectingPredicate( filterColumn, predicateRenderer );
				}
				else if ( filterColumn.text() ) {
					// A literal that is distinct from the value of the column, which null is as well,
					// but an empty text, which Weaviate considers to be null, has to be compared
					appendSql( "{\"operator\":\"Or\",\"operands\":[" );
					appendNullRejectingPredicate( filterColumn, predicateRenderer );
					appendSql( COMMA_SEPARATOR );
					appendNullnessPredicate( filterColumn, true );
					appendSql( "]}" );
				}
				else {
					// A literal that is distinct from the value of the column, which null is as well,
					// and the condition of Weaviate also matches the objects that have no value
					predicateRenderer.run();
				}
			}
			else {
				appendCondition( filterColumn, rangeOperator( effectiveOperator ), () -> renderOperand( value ) );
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
				throw new UnsupportedOperationException( "Weaviate does not support a negated between on a vector distance" );
			}
			addVectorSearch( kind, functionExpression );
			addDistanceFilter( kind, ComparisonOperator.GREATER_THAN_OR_EQUAL, betweenPredicate.getLowerBound() );
			addDistanceFilter( kind, ComparisonOperator.LESS_THAN_OR_EQUAL, betweenPredicate.getUpperBound() );
			appendSql( TRUE_CONSTANT );
			return;
		}
		final FilterColumn filterColumn = filterColumn( expression );
		appendSql( effectivelyNegated ? "{\"operator\":\"Or\",\"operands\":[" : "{\"operator\":\"And\",\"operands\":[" );
		appendCondition( filterColumn, effectivelyNegated ? "LessThan" : "GreaterThanEqual", () -> renderOperand( betweenPredicate.getLowerBound() ) );
		appendSql( COMMA_SEPARATOR );
		appendCondition( filterColumn, effectivelyNegated ? "GreaterThan" : "LessThanEqual", () -> renderOperand( betweenPredicate.getUpperBound() ) );
		appendSql( "]}" );
	}

	@Override
	protected void renderInListPredicate(InListPredicate inListPredicate) {
		final List<Expression> listExpressions = inListPredicate.getListExpressions();
		if ( listExpressions.isEmpty() ) {
			throw new UnsupportedOperationException( "Weaviate does not support an empty in list" );
		}
		final Expression testExpression = unwrapTuple( inListPredicate.getTestExpression() );
		final boolean effectivelyNegated = inListPredicate.isNegated() != negated;
		final FilterColumn filterColumn = filterColumn( testExpression );
		if ( effectivelyNegated ) {
			appendNullRejectingPredicate(
					filterColumn,
					() -> appendCondition( filterColumn, "ContainsNone", () -> renderOperandList( listExpressions ) )
			);
		}
		else {
			appendCondition( filterColumn, "ContainsAny", () -> renderOperandList( listExpressions ) );
		}
	}

	@Override
	protected void renderInArrayPredicate(InArrayPredicate inArrayPredicate) {
		// The driver expands the array that is bound to the parameter
		final Expression testExpression = unwrapTuple( inArrayPredicate.getTestExpression() );
		final Runnable operandRenderer = () -> inArrayPredicate.getArrayParameter().accept( this );
		final FilterColumn filterColumn = filterColumn( testExpression );
		if ( negated ) {
			appendNullRejectingPredicate(
					filterColumn,
					() -> appendCondition( filterColumn, "ContainsNone", operandRenderer )
			);
		}
		else {
			appendCondition( filterColumn, "ContainsAny", operandRenderer );
		}
	}

	@Override
	protected void renderLikePredicateExpression(LikePredicate likePredicate) {
		final FilterColumn filterColumn = filterColumn( likePredicate.getMatchExpression() );
		if ( filterColumn.valueKind() != ValueKind.TEXT ) {
			throw new UnsupportedOperationException( "Weaviate only supports like on a text column, but got: " + filterColumn.path() );
		}
		if ( !likePredicate.isCaseSensitive() ) {
			throw new UnsupportedOperationException( "Case-insensitive like is not supported by Weaviate" );
		}
		final Expression pattern = unwrapTuple( likePredicate.getPattern() );
		if ( pattern == null || !isParameter( pattern ) && !( pattern instanceof Literal ) ) {
			throw new UnsupportedOperationException( "Weaviate only supports a literal or parameter as like pattern" );
		}
		final Expression escapeCharacter = likePredicate.getEscapeCharacter();
		if ( escapeCharacter != null && !isParameter( escapeCharacter ) && !( escapeCharacter instanceof Literal ) ) {
			throw new UnsupportedOperationException(
					"Weaviate only supports a literal or parameter as like escape character" );
		}
		final boolean negatedLike = likePredicate.isNegated() != negated;
		// The driver translates the pattern to a pattern of Weaviate, since the pattern
		// might only be known when the statement is executed
		final Runnable predicateRenderer = () -> {
			appendSql( "{\"path\":[" );
			appendJsonString( filterColumn.path() );
			appendSql( "],\"operator\":\"SqlLike\",\"valueText\":" );
			renderOperand( pattern );
			if ( escapeCharacter != null ) {
				appendSql( ",\"escape\":" );
				renderOperand( escapeCharacter );
			}
			appendSql( '}' );
		};
		if ( negatedLike ) {
			// The pattern or the escape character might be null, in which case the driver lets the condition
			// match no object, which the negation must not turn into matching every object
			final String patternMarker = operandJson( pattern );
			appendSql( "{\"operator\":\"And\",\"operands\":[" );
			appendNullRejectingPredicate( filterColumn, () -> appendNegation( predicateRenderer ) );
			appendSql( ",{\"" + WeaviateJsonHelper.IS_NOT_NULL_KEY + "\":" + patternMarker + "}" );
			if ( escapeCharacter != null ) {
				appendSql( ",{\"" + WeaviateJsonHelper.IS_NOT_NULL_KEY + "\":" + operandJson( escapeCharacter ) + "}" );
			}
			appendSql( "]}" );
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
					"Weaviate only supports null predicates on columns, but got: " + nullnessPredicate.getExpression() );
		}
		final String column = columnReference.getColumnExpression();
		if ( !isIdColumn( columnReference ) && isVectorColumn( column ) ) {
			throw new UnsupportedOperationException(
					"Weaviate does not support null predicates on a vector column, but got: " + column );
		}
		final FilterColumn filterColumn = filterColumn( nullnessPredicate.getExpression() );
		// Weaviate can tell whether binary data is present, although it can't compare it
		appendNullnessPredicate(
				filterColumn.valueKind() == ValueKind.BINARY
						? new FilterColumn( filterColumn.path(), ValueKind.BOOLEAN, false )
						: filterColumn,
				isNull
		);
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
			appendCondition( filterPath( expression ), "Equal", "valueBoolean", () -> appendSql( value ) );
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
	 * Renders a predicate on an array column, see {@link WeaviateArrayContainsFunction}.
	 */
	void renderArrayPredicate(ArrayPredicateKind kind, Expression haystack, Expression needle) {
		final FilterColumn filterColumn = filterColumn( haystack );
		final Runnable needleRenderer = () -> {
			if ( isValue( needle ) ) {
				renderOperand( needle );
			}
			else {
				// E.g. an array constructor
				needle.accept( this );
			}
		};
		if ( !negated ) {
			appendCondition( filterColumn, kind == ArrayPredicateKind.INCLUDES ? "ContainsAll" : "ContainsAny", needleRenderer );
		}
		else if ( kind == ArrayPredicateKind.INCLUDES ) {
			// An element of the needle might be null, in which case the driver lets the condition
			// match no object, which the negation must not turn into matching every object
			final String oldBuffer = getSqlBuffer().toString();
			getSqlBuffer().setLength( 0 );
			needleRenderer.run();
			final String needleJson = getSqlBuffer().toString();
			getSqlBuffer().setLength( 0 );
			getSqlBuffer().append( oldBuffer );
			appendSql( "{\"operator\":\"And\",\"operands\":[" );
			appendNullRejectingPredicate(
					filterColumn,
					() -> appendNegation( () -> appendCondition( filterColumn, "ContainsAll", () -> appendSql( needleJson ) ) )
			);
			appendSql( COMMA_SEPARATOR );
			// Matches every object, unless the needle is or contains null
			appendSql( "{\"" + WeaviateJsonHelper.NO_NULL_KEY + "\":" + needleJson + "}" );
			appendSql( "]}" );
		}
		else {
			appendNullRejectingPredicate( filterColumn, () -> appendCondition( filterColumn, "ContainsNone", needleRenderer ) );
		}
	}

	// ~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~~
	// Values

	/**
	 * Renders the value expression as value, which is a parameter marker for parameters.
	 */
	private WeaviateValue renderValue(Expression expression) {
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
			return new WeaviateParameterValue( lastParameterPosition - 1 );
		}
		else if ( expression instanceof ColumnWriteFragment columnWriteFragment ) {
			if ( !columnWriteFragment.getParameters().isEmpty() ) {
				throw new UnsupportedOperationException(
						"Weaviate only supports simple column write fragments, but got: " + columnWriteFragment.getFragment() );
			}
			final JdbcType jdbcType = columnWriteFragment.getSqlTypedMapping().getJdbcMapping().getJdbcType();
			final String fragment = columnWriteFragment.getFragment();
			if ( "null".equalsIgnoreCase( fragment ) ) {
				return new WeaviateNullValue();
			}
			else if ( fragment.startsWith( "\"" ) ) {
				// String literals are rendered as JSON by the dialect
				return WeaviateJsonHelper.parseValue( fragment );
			}
			else if ( jdbcType.isInteger() ) {
				return new WeaviateNumberValue( Long.parseLong( fragment ) );
			}
			else if ( jdbcType.isNumber() ) {
				return new WeaviateNumberValue( Double.parseDouble( fragment ) );
			}
			else if ( jdbcType.isString() ) {
				return new WeaviateStringValue( QuotingHelper.unquoteStringLiteral( fragment ) );
			}
			else if ( "true".equals( fragment ) || "false".equals( fragment ) ) {
				return new WeaviateBooleanValue( Boolean.parseBoolean( fragment ) );
			}
			else {
				throw new IllegalArgumentException( "Unsupported jdbc type for literal value rendering: " + jdbcType );
			}
		}
		else if ( expression instanceof Literal ) {
			return toValue( getLiteralValue( expression ) );
		}
		throw new UnsupportedOperationException(
				"Weaviate only supports literals and parameters as values, but got: " + expression );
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
			throw new UnsupportedOperationException( "Casts are not supported by Weaviate" );
		}
	}

	@Override
	protected void renderWrappedParameter(JdbcParameter jdbcParameter) {
		renderBoundParameter( jdbcParameter );
	}

	@Override
	protected void renderParameterAsParameter(int position, JdbcParameter jdbcParameter) {
		lastParameterPosition = position;
		appendSql( WeaviateJsonHelper.toJson( new WeaviateParameterValue( position - 1 ) ) );
	}

	@Override
	protected void renderColumnWriteFragment(ColumnWriteFragment columnWriteFragment) {
		if ( columnWriteFragment.getParameters().isEmpty() ) {
			super.renderColumnWriteFragment( columnWriteFragment );
		}
		else if ( columnWriteFragment.getParameters().size() > 1 || !columnWriteFragment.getFragment().equals( "?" ) ) {
			throw new UnsupportedOperationException(
					"Weaviate only supports simple column write fragments, but got: " + columnWriteFragment.getFragment() );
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

	private static boolean hasGeneratedId(ModelPartContainer targetPart) {
		if ( targetPart instanceof EntityMappingType entityMappingType ) {
			final Generator generator = entityMappingType.getEntityPersister().getGenerator();
			// The id that a foreign generator produces is the id of another entity, which is not necessarily generated.
			// A generator that allows assigned identifiers might not generate the id either
			return generator != null && !( generator instanceof Assigned ) && !( generator instanceof ForeignGenerator )
					&& !generator.allowAssignedIdentifiers();
		}
		return false;
	}

	@Override
	protected void renderStandardTableInsert(TableInsertStandard tableInsert) {
		if ( tableInsert.getNumberOfReturningColumns() > 0 ) {
			throw new UnsupportedOperationException( "Weaviate does not support generated values" );
		}
		withClause( Clause.INSERT, () -> {
			final WeaviateAdd add = new WeaviateAdd( tableInsert.getMutatingTable().getTableName() );
			weaviateStatement = add;
			final ModelPartContainer targetPart = targetPart( tableInsert );
			// An object with a generated id can't exist yet, so there is no need to detect an id that exists,
			// which allows to create such objects with a batch request
			if ( hasGeneratedId( targetPart ) ) {
				add.setMode( WeaviateAdd.Mode.UPSERT );
			}
			idColumn = getPrimaryKey( targetPart ).getSelectionExpression();
			registerAffectedTable( tableInsert.getMutatingTable().getTableName() );

			withClause( Clause.VALUES, () -> {
				final Map<String, WeaviateValue> record = records().addRecord();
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
			throw new UnsupportedOperationException( "SQL restrictions are not supported for updates by Weaviate" );
		}
		else if ( tableUpdate.getNumberOfReturningColumns() > 0 ) {
			throw new UnsupportedOperationException( "Returning clause is not supported for updates by Weaviate" );
		}

		withClause( Clause.UPDATE, () -> {
			final WeaviateUpdate update = new WeaviateUpdate( tableUpdate.getMutatingTable().getTableName() );
			weaviateStatement = update;
			idColumn = getPrimaryKey( targetPart( tableUpdate ) ).getSelectionExpression();
			registerAffectedTable( tableUpdate.getMutatingTable().getTableName() );

			final Map<String, WeaviateValue> record = records().addRecord();
			withClause( Clause.SET, () -> tableUpdate.forEachValueBinding( (columnPosition, columnValueBinding) -> record.put(
					columnValueBinding.getColumnReference().getColumnExpression(),
					renderValue( columnValueBinding.getValueExpression() )
			) ) );
			// An update that sets all columns of the collection, which is what the update of an entity does by default,
			// allows the driver to replace the object, when a property or vector is to be removed
			boolean complete = true;
			for ( String column : collectionColumns().columns() ) {
				if ( !column.equals( idColumn ) && !record.containsKey( column ) ) {
					complete = false;
					break;
				}
			}
			update.setComplete( complete );
			withClause( Clause.WHERE, () -> applyTableRestrictions( tableUpdate ) );
		} );
		finishStatement();
	}

	@Override
	protected void renderStandardTableDelete(TableDeleteStandard tableDelete) {
		if ( tableDelete.getWhereFragment() != null ) {
			throw new UnsupportedOperationException( "SQL restrictions are not supported for deletes by Weaviate" );
		}
		weaviateStatement = new WeaviateDelete( tableDelete.getMutatingTable().getTableName() );
		idColumn = getPrimaryKey( targetPart( tableDelete ) ).getSelectionExpression();
		registerAffectedTable( tableDelete.getMutatingTable().getTableName() );

		withClause( Clause.WHERE, () -> applyTableRestrictions( tableDelete ) );
		finishStatement();
	}

	/**
	 * Applies the key restrictions of the mutation. A restriction on the id column becomes an id restriction,
	 * whereas other restrictions e.g. on a foreign key or discriminator column become filter conditions.
	 */
	private void applyTableRestrictions(AbstractRestrictedTableMutation<?> mutation) {
		final EntityMappingType entityMappingType = targetPart( mutation ).asEntityMappingType();
		final String versionColumn = entityMappingType == null || entityMappingType.getVersionMapping() == null
				? null
				: entityMappingType.getVersionMapping().getSelectionExpression();
		final List<WeaviateValue> ids = new ArrayList<>( 1 );
		final List<JsonElement> filters = new ArrayList<>();
		mutation.forEachKeyBinding( (position, columnValueBinding) ->
				addTableRestriction( columnValueBinding, ids, filters ) );
		mutation.forEachOptimisticLockBinding( (position, columnValueBinding) -> {
			if ( columnValueBinding.getColumnReference().getColumnExpression().equals( versionColumn ) ) {
				throw new UnsupportedOperationException( "Optimistic locking is not supported by Weaviate" );
			}
			addTableRestriction( columnValueBinding, ids, filters );
		} );
		if ( !ids.isEmpty() ) {
			filterable().setIds( ids );
		}
		setWhere( filters );
	}

	private void addTableRestriction(ColumnValueBinding columnValueBinding, List<WeaviateValue> ids, List<JsonElement> filters) {
		final String column = columnValueBinding.getColumnReference().getColumnExpression();
		if ( !column.equals( idColumn ) && isVectorColumn( column ) ) {
			throw new UnsupportedOperationException( "Weaviate does not support restrictions on the vector column: " + column );
		}
		final ValueKind valueKind = valueKind( columnValueBinding.getColumnReference().getJdbcMapping() );
		final JsonArray path = new JsonArray( 1 );
		path.add( column );
		if ( columnValueBinding.getValueExpression() == null ) {
			if ( column.equals( idColumn ) ) {
				throw new UnsupportedOperationException( "Weaviate does not support a null restriction on the id" );
			}
			final JsonObject isNull = new JsonObject();
			isNull.add( "path", path );
			isNull.addProperty( "operator", "IsNull" );
			isNull.addProperty( "valueBoolean", true );
			if ( valueKind == ValueKind.TEXT
					&& !( columnValueBinding.getColumnReference().getJdbcMapping().getJdbcType() instanceof ArrayJdbcType ) ) {
				// Weaviate considers an empty text to be null
				final JsonObject notEmpty = new JsonObject();
				notEmpty.add( "path", path );
				notEmpty.addProperty( "operator", "NotEqual" );
				notEmpty.addProperty( "valueText", "" );
				final JsonArray operands = new JsonArray( 2 );
				operands.add( isNull );
				operands.add( notEmpty );
				final JsonObject condition = new JsonObject();
				condition.addProperty( "operator", "And" );
				condition.add( "operands", operands );
				filters.add( condition );
			}
			else {
				filters.add( isNull );
			}
			return;
		}
		final WeaviateValue value = renderValue( columnValueBinding.getValueExpression() );
		if ( column.equals( idColumn ) ) {
			ids.add( value );
		}
		else {
			if ( valueKind.valueKey == null ) {
				throw new UnsupportedOperationException( "Weaviate does not support restrictions on binary data, but got a restriction on: " + column );
			}
			final JsonObject condition = new JsonObject();
			condition.add( "path", path );
			condition.addProperty( "operator", "Equal" );
			condition.add( valueKind.valueKey, JsonParser.parseString( WeaviateJsonHelper.toJson( value ) ) );
			filters.add( condition );
		}
	}

	@Override
	protected void renderCustomTableInsert(TableInsertCustomSql tableInsert) {
		throw new UnsupportedOperationException( "Custom SQL is not supported by Weaviate" );
	}

	@Override
	protected void renderCustomTableDelete(TableDeleteCustomSql tableDelete) {
		throw new UnsupportedOperationException( "Custom SQL is not supported by Weaviate" );
	}

	@Override
	protected void renderCustomTableUpdate(TableUpdateCustomSql tableUpdate) {
		throw new UnsupportedOperationException( "Custom SQL is not supported by Weaviate" );
	}

	@Override
	protected void renderOptionalTableUpdate(OptionalTableUpdate tableUpdate) {
		throw new UnsupportedOperationException( "Optional table updates are not supported by Weaviate" );
	}

	/**
	 * Creates the operation for an upsert, which is translated to the upsert operation of Weaviate.
	 */
	public MutationOperation createUpsertOperation(OptionalTableUpdate optionalTableUpdate) {
		if ( optionalTableUpdate.getNumberOfOptimisticLockBindings() > 0 ) {
			throw new UnsupportedOperationException( "Optimistic locking is not supported by Weaviate" );
		}
		return DeleteOrUpsertOperation.create( optionalTableUpdate, () -> {
			renderUpsert( optionalTableUpdate );
			return new UpsertOperation(
					optionalTableUpdate.getMutatingTable().getTableMapping(),
					optionalTableUpdate.getMutationTarget(),
					getSql(),
					// Weaviate does not report whether a record was created or updated
					new Expectation.None(),
					getParameterBinders()
			);
		} );
	}

	private void renderUpsert(OptionalTableUpdate optionalTableUpdate) {
		weaviateStatement = new WeaviateAdd( optionalTableUpdate.getMutatingTable().getTableName(), WeaviateAdd.Mode.UPSERT );
		final ModelPartContainer targetPart = targetPart( optionalTableUpdate );
		idColumn = getPrimaryKey( targetPart ).getSelectionExpression();
		registerAffectedTable( optionalTableUpdate.getMutatingTable().getTableName() );

		final Map<String, WeaviateValue> record = records().addRecord();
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
		return new UnsupportedOperationException( feature + " is not supported by Weaviate" );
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
