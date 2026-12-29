/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.milvus.internal;

import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.InsertConflictRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.ReturningRenderingPlan;
import org.hibernate.dialect.sql.ast.spi.ReturningRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.SetReturningFunctionRenderingSupport;
import org.hibernate.dialect.sql.ast.spi.SqlAstTranslationRequest;
import io.milvus.v2.common.IndexParam;
import org.hibernate.Locking;
import org.hibernate.dialect.sql.ast.spi.SelectItemReferenceStrategy;
import org.hibernate.internal.util.MathHelper;
import org.hibernate.internal.util.QuotingHelper;
import org.hibernate.metamodel.mapping.DiscriminatorMapping;
import org.hibernate.metamodel.mapping.EntityMappingType;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.mapping.ModelPartContainer;
import org.hibernate.metamodel.mapping.PluralAttributeMapping;
import org.hibernate.metamodel.mapping.SelectableMapping;
import org.hibernate.metamodel.mapping.ValuedModelPart;
import org.hibernate.milvus.MilvusDialect;
import org.hibernate.milvus.jdbc.AbstractMilvusCollectionStatement;
import org.hibernate.milvus.jdbc.AbstractMilvusFilterableStatement;
import org.hibernate.milvus.jdbc.AbstractMilvusQuery;
import org.hibernate.milvus.jdbc.MilvusBooleanValue;
import org.hibernate.milvus.jdbc.MilvusDelete;
import org.hibernate.milvus.jdbc.MilvusFilterFragment;
import org.hibernate.milvus.jdbc.MilvusFloatVectorValue;
import org.hibernate.milvus.jdbc.MilvusHelper;
import org.hibernate.milvus.jdbc.MilvusHybridAnnSearch;
import org.hibernate.milvus.jdbc.MilvusHybridSearch;
import org.hibernate.milvus.jdbc.MilvusInsert;
import org.hibernate.milvus.jdbc.MilvusInsertOrUpdate;
import org.hibernate.milvus.jdbc.MilvusJsonHelper;
import org.hibernate.milvus.jdbc.MilvusNumberValue;
import org.hibernate.milvus.jdbc.MilvusParameterValue;
import org.hibernate.milvus.jdbc.MilvusQuery;
import org.hibernate.milvus.jdbc.MilvusSearch;
import org.hibernate.milvus.jdbc.MilvusSearchRequest;
import org.hibernate.milvus.jdbc.MilvusStatementDefinition;
import org.hibernate.milvus.jdbc.MilvusStringValue;
import org.hibernate.milvus.jdbc.MilvusTypedValue;
import org.hibernate.milvus.jdbc.MilvusUpsert;
import org.hibernate.sql.ast.spi.query.predicate.Junction;
import org.hibernate.sql.ast.spi.query.predicate.GroupedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.NegatedPredicate;
import org.hibernate.sql.ast.spi.query.predicate.SqlFragmentPredicate;
import org.hibernate.query.IllegalQueryOperationException;
import org.hibernate.query.SortDirection;
import org.hibernate.query.common.FetchClauseType;
import org.hibernate.query.sqm.ComparisonOperator;
import org.hibernate.query.sqm.sql.internal.BasicValuedPathInterpretation;
import org.hibernate.query.sqm.sql.internal.SqmParameterInterpretation;
import org.hibernate.query.sqm.tree.spi.expression.Conversion;
import org.hibernate.sql.ast.spi.translation.Clause;
import org.hibernate.dialect.sql.ast.spi.AbstractSqlAstTranslator;
import org.hibernate.sql.ast.spi.query.MutationStatement;
import org.hibernate.sql.ast.spi.Statement;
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
import org.hibernate.sql.ast.spi.query.predicate.InArrayPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InListPredicate;
import org.hibernate.sql.ast.spi.query.predicate.InSubQueryPredicate;
import org.hibernate.sql.ast.spi.query.predicate.LikePredicate;
import org.hibernate.sql.ast.spi.query.predicate.NullnessPredicate;
import org.hibernate.sql.ast.spi.query.predicate.Predicate;
import org.hibernate.sql.ast.spi.query.predicate.ThruthnessPredicate;
import org.hibernate.sql.ast.spi.query.select.QueryGroup;
import org.hibernate.sql.ast.spi.query.select.QuerySpec;
import org.hibernate.sql.ast.spi.query.select.SelectClause;
import org.hibernate.sql.ast.spi.query.select.SelectStatement;
import org.hibernate.sql.ast.spi.query.select.SortSpecification;
import org.hibernate.sql.ast.spi.query.update.Assignment;
import org.hibernate.sql.ast.spi.query.update.UpdateStatement;
import org.hibernate.sql.exec.ExecutionException;
import org.hibernate.sql.exec.internal.AbstractJdbcParameter;
import org.hibernate.sql.exec.internal.JdbcParameterImpl;
import org.hibernate.sql.exec.internal.SqlTypedMappingJdbcParameter;
import org.hibernate.sql.exec.spi.ExecutionContext;
import org.hibernate.sql.exec.spi.JdbcOperation;
import org.hibernate.sql.exec.spi.JdbcParameterBinder;
import org.hibernate.sql.exec.spi.JdbcParameterBinding;
import org.hibernate.sql.exec.spi.JdbcParameterBindings;
import org.hibernate.sql.model.LegacyMutationTarget;
import org.hibernate.sql.ast.spi.model.AbstractTableMutation;
import org.hibernate.sql.ast.spi.model.ColumnValueParameter;
import org.hibernate.sql.ast.spi.model.ColumnWriteFragment;
import org.hibernate.sql.ast.spi.model.OptionalTableUpdate;
import org.hibernate.sql.ast.spi.model.TableDeleteCustomSql;
import org.hibernate.sql.ast.spi.model.TableDeleteStandard;
import org.hibernate.sql.ast.spi.model.TableInsertCustomSql;
import org.hibernate.sql.ast.spi.model.TableInsertStandard;
import org.hibernate.sql.ast.spi.model.TableUpdateCustomSql;
import org.hibernate.sql.ast.spi.model.TableUpdateStandard;
import org.hibernate.tool.schema.extract.spi.ColumnTypeInformation;
import org.hibernate.type.BasicPluralType;
import org.hibernate.type.BasicType;
import org.hibernate.type.SqlTypes;
import org.hibernate.type.descriptor.java.JavaType;
import org.hibernate.type.descriptor.java.spi.JavaTypeRegistry;
import org.hibernate.type.descriptor.jdbc.JdbcType;
import org.hibernate.type.spi.TypeConfiguration;

import java.math.BigDecimal;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;

public class MilvusSqlAstTranslator<T extends JdbcOperation> extends AbstractSqlAstTranslator<T> {

	public static final String DEFAULT_EMBEDDING_FIELD = "embedding";

	private static final Set<String> SUPPORTED_AGGREGATE_FUNCTIONS = Set.of( "count", "sum", "avg", "min", "max" );
	// Constant predicates in a form that Milvus can parse
	private static final String ALWAYS_TRUE = "1==1";
	private static final String ALWAYS_FALSE = "1==0";

	private MilvusStatementDefinition milvusStatement;

	public MilvusSqlAstTranslator(SqlAstTranslationRequest<? extends Statement, T> request) {
		super( request );
	}

	/**
	 * The base translator reads the final statement from its SQL buffer,
	 * so the JSON representation of the Milvus statement is written to it once the statement was built.
	 */
	private void finishStatement() {
		final StringBuilder buffer = getSqlBuffer();
		buffer.setLength( 0 );
		buffer.append( MilvusJsonHelper.serializeDefinition( milvusStatement ) );
	}

	@Override
	protected ReturningRenderingSupport getReturningRenderingSupport() {
		// Milvus statements never render a returning clause, but the base translator needs a plan
		// for inserts that return generated values. See #renderReturningClause(List)
		return request -> request.returningColumns().isEmpty()
				? new ReturningRenderingPlan.None()
				: new ReturningRenderingPlan.Clause();
	}

	@Override
	protected void renderReturningClause(List<ColumnReference> returningColumns) {
		// Nothing to render, since the buffer already contains the JSON representation of the statement
	}

	@Override
	protected SetReturningFunctionRenderingSupport getSetReturningFunctionRenderingSupport() {
		return request -> {
			throw new UnsupportedOperationException();
		};
	}




	@Override
	protected void renderSelectStatement(SelectStatement statement) {
		final QuerySpec querySpec = statement.getQuerySpec();
		final List<Expression> groupByClauseExpressions = querySpec.getGroupByClauseExpressions();
		if ( !statement.getCteStatements().isEmpty() ) {
			throw new UnsupportedOperationException( "CTEs are not supported by Milvus" );
		}
		// To do group by, one must use a "search" instead of "query"
		milvusStatement = groupByClauseExpressions != null && !groupByClauseExpressions.isEmpty()
				? new MilvusSearch()
				: new MilvusQuery();
		super.renderSelectStatement( statement );
		finishStatement();
	}

	@Override
	protected void renderDeleteStatementOnly(DeleteStatement statement) {
		milvusStatement = new MilvusDelete();
		renderDeleteClause( statement );
		if ( hasNonTrivialFromClause( statement.getFromClause() ) ) {
			throw new UnsupportedOperationException( "Joins in deletes are not supported by Milvus" );
		}
		visitWhereClausePredicate( statement.getRestriction() );
		if ( !statement.getReturningColumns().isEmpty() ) {
			throw new UnsupportedOperationException( "Returning columns in deletes are not supported by Milvus" );
		}
		finishStatement();
	}

	@Override
	protected void renderDeleteClause(DeleteStatement statement) {
		withClause( Clause.DELETE, () -> renderDmlTargetTableExpression( statement.getTargetTable() ) );
	}


	@Override
	protected void renderUpdateStatementOnly(UpdateStatement statement) {
		milvusStatement = new MilvusUpsert();
		renderUpdateClause( statement );
		renderSetClause( statement.getAssignments() );
		visitWhereClausePredicate( statement.getRestriction() );
		if ( !statement.getReturningColumns().isEmpty() ) {
			throw new UnsupportedOperationException( "Returning columns in updates are not supported by Milvus" );
		}
		finishStatement();
	}

	@Override
	protected void renderUpdateClause(UpdateStatement updateStatement) {
		withClause( Clause.UPDATE, () -> renderDmlTargetTableExpression( updateStatement.getTargetTable() ) );
	}

	@Override
	protected InsertConflictRenderingSupport getInsertConflictRenderingSupport() {
		return request -> switch ( request.action() ) {
			case NONE -> new InsertConflictRenderingPlan.None();
			// Milvus has no ignore-on-duplicate insert, but an upsert replaces the row with the same primary key
			case DO_UPDATE -> {
				if ( request.constraintName() != null || request.predicate() != null ) {
					throw new IllegalQueryOperationException(
							"Insert conflict 'do update' clause with constraint name or predicate is not supported by Milvus" );
				}
				yield new InsertConflictRenderingPlan.Standard();
			}
			case DO_NOTHING -> throw new IllegalQueryOperationException(
					"Insert conflict 'do nothing' clause is not supported by Milvus" );
		};
	}

	@Override
	protected void renderInsertStatement(InsertSelectStatement statement, InsertConflictRenderingPlan conflictPlan) {
		final ConflictClause conflictClause = statement.getConflictClause();
		if ( conflictClause == null ) {
			buildInsertStatement( statement, false );
			return;
		}
		// Milvus upserts always apply to the primary key and replace the whole row
		final List<String> constraintColumnNames = conflictClause.getConstraintColumnNames();
		if ( !conflictClause.isDoUpdate()
				|| !constraintColumnNames.isEmpty() && !( constraintColumnNames.size() == 1
						&& constraintColumnNames.get( 0 ).equals( getPrimaryKey().getSelectionExpression() ) ) ) {
			throw new IllegalQueryOperationException(
					"Milvus only supports insert conflict clauses that update on conflict of the primary key" );
		}
		buildInsertStatement( statement, true );
	}

	private void buildInsertStatement(InsertSelectStatement statement, boolean upsert) {
		if ( statement.getSourceSelectStatement() != null ) {
			throw new UnsupportedOperationException();
		}
		withClause( Clause.INSERT, () -> {
			final MilvusInsertOrUpdate insert = upsert ? new MilvusUpsert() : new MilvusInsert();
			milvusStatement = (MilvusStatementDefinition) insert;

			insert.setCollectionName( ( (LegacyMutationTarget<?>) statement.getMutationTarget() ).getIdentifierTableName() );
			registerAffectedTable( statement.getTargetTable() );

			withClause( Clause.VALUES, () -> {
				final List<ColumnReference> targetColumns = statement.getTargetColumns();
				for ( Values values : statement.getValuesList() ) {
					final Map<String, MilvusTypedValue> valueMap = new LinkedHashMap<>();
					final List<Expression> expressions = values.getExpressions();
					for ( int i = 0; i < expressions.size(); i++ ) {
						final Expression valueExpression = expressions.get( i );
						if ( !isParameter( valueExpression ) ) {
							throw new UnsupportedOperationException( "Need a parameter expression for inserts" );
						}
						valueMap.put( targetColumns.get( i ).getColumnReference().getColumnExpression(),
								renderValue( valueExpression ) );
					}
					addDefaultEmbeddingDataIfNeeded( valueMap, statement );
					insert.getData().add( valueMap );
				}
			} );
		} );
		finishStatement();
	}

	private void addDefaultEmbeddingDataIfNeeded(Map<String, MilvusTypedValue> valueMap, MutationStatement statement) {
		addDefaultEmbeddingDataIfNeeded( valueMap, (LegacyMutationTarget<?>) statement.getMutationTarget() );
	}

	private void addDefaultEmbeddingDataIfNeeded(Map<String, MilvusTypedValue> valueMap, AbstractTableMutation<?> mutation) {
		addDefaultEmbeddingDataIfNeeded( valueMap, (LegacyMutationTarget<?>) mutation.getMutationTarget() );
	}

	private void addDefaultEmbeddingDataIfNeeded(Map<String, MilvusTypedValue> valueMap, LegacyMutationTarget<?> mutationTarget) {
		if ( getDialect().getVersion().isBefore( 3 )
			&& ((MilvusDialect) getDialect()).isAddMissingVectorField()
			&& !hasVector( mutationTarget.getTargetPart() ) ) {
			valueMap.put( DEFAULT_EMBEDDING_FIELD, new MilvusFloatVectorValue( new float[]{ 0, 0 } ) );
		}
	}

	@Override
	protected void renderAssignment(Assignment assignment) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderQueryGroup(QueryGroup queryGroup) {
		throw new UnsupportedOperationException("QueryGroups are not supported by Milvus");
	}

	@Override
	protected void renderQueryClauses(QuerySpec querySpec) {
		final Predicate havingClauseRestrictions = querySpec.getHavingClauseRestrictions();
		if ( havingClauseRestrictions != null && !havingClauseRestrictions.isEmpty() ) {
			throw new UnsupportedOperationException( "Having clause is not supported by Milvus" );
		}
		final List<SortSpecification> sortSpecifications = querySpec.getSortSpecifications();
		if ( sortSpecifications != null && !sortSpecifications.isEmpty() ) {
			final SortSpecification sortSpecification = sortSpecifications.get( 0 );
			final Expression sortExpression = resolveAliasedExpression( sortSpecification.getSortExpression() );

			final DistanceFunctionKind sortDistanceFunctionKind;
			if ( sortSpecifications.size() == 1
				&& sortExpression instanceof FunctionExpression sortFunction
				&& (sortDistanceFunctionKind = getDistanceFunctionKind( sortFunction )) != null ) {
				if ( sortDistanceFunctionKind.getDefaultOrder() != sortSpecification.getSortOrder() ) {
					throw new UnsupportedOperationException(
							"Milvus only supports ordering by vector distance in the natural order. For " + sortDistanceFunctionKind + " " + sortDistanceFunctionKind.getDefaultOrder() + " is expected but got " + sortSpecification.getSortOrder() );
				}
				// The order requires a vector search, even if the distance is not selected
				addVectorSearch( sortDistanceFunctionKind, sortFunction );
			}
			else {
				// todo (milvus): version 3.0 supports order_by for query and order_by_fields for search methods
				throw new UnsupportedOperationException( "Milvus only supports ordering by vector distance" );
			}
		}

		visitSelectClause( querySpec.getSelectClause() );
		renderMilvusFromClause( querySpec.getFromClause() );
		visitWhereClausePredicate( querySpec.getWhereClauseRestrictions() );
		visitGroupByClause( querySpec );
		visitOffsetFetchClause( querySpec );
		// The locking clause is rendered by the base translator after the query clauses
	}

	protected void visitWhereClausePredicate(Predicate whereClauseRestrictions) {
		assert getSqlBuffer().isEmpty();

		if ( milvusStatement instanceof MilvusUpsert ) {
			if ( !hasWhere( whereClauseRestrictions ) ) {
				throw new UnsupportedOperationException( "Milvus only supports updates by primary key" );
			}
			// The id is extracted in renderWhereClause
			visitWhereClause( whereClauseRestrictions );
		}
		else {
			if ( milvusStatement instanceof MilvusQuery query ) {
				final List<Expression> idsValues = determineIdValues( whereClauseRestrictions, false );
				if ( idsValues != null ) {
					final List<MilvusTypedValue> typedValues = new ArrayList<>( idsValues.size() );
					for ( Expression idsValue : idsValues ) {
						typedValues.add( renderValue( idsValue ) );
					}
					query.setIds( typedValues );
					return;
				}
			}
			else if ( milvusStatement instanceof MilvusDelete delete ) {
				final List<Expression> idsValues = determineIdValues( whereClauseRestrictions, false );
				if ( idsValues != null ) {
					final List<MilvusTypedValue> typedValues = new ArrayList<>( idsValues.size() );
					for ( Expression idsValue : idsValues ) {
						typedValues.add( renderValue( idsValue ) );
					}
					delete.setIds( typedValues );
					return;
				}
			}
			visitWhereClause( whereClauseRestrictions );
			getSqlBuffer().replace( 0, " where ".length(), "" );

			if ( milvusStatement instanceof AbstractMilvusQuery query ) {
				final String filter = determineFilter();
				if ( filter.isEmpty() ) {
					// On an empty filter, default the limit to the maximum possible value
					query.setLimit( 16384L );
				}
				query.setFilter( filter );
			}
			else if ( milvusStatement instanceof MilvusDelete delete ) {
				final String filter = determineFilter();
				if ( filter.isEmpty() ) {
					// Delete without filter and ids list doesn't work, and always true constants also don't work,
					// so we have to use a primary key not null predicate instead
					delete.setFilter( getPrimaryKey().getSelectionExpression() + " is not null" );
				}
				else {
					delete.setFilter( filter );
				}
			}
			else {
				throw new UnsupportedOperationException( "MilvusStatement is not supported by Milvus" );
			}
			getSqlBuffer().setLength( 0 );
		}
	}

	@Override
	protected void renderWhereClause(Predicate restrictions, Predicate additionalRestrictions) {
		if ( milvusStatement instanceof MilvusUpsert upsert ) {
			if ( restrictions != null && additionalRestrictions != null ) {
				throw new UnsupportedOperationException( "Milvus only supports updates by primary key" );
			}
			final Predicate predicate = restrictions == null ? additionalRestrictions : restrictions;
			final List<Expression> idsValues = determineIdValues( predicate, true );
			if ( idsValues.size() > 1 || !idsValues.isEmpty() && isArrayExpression( idsValues.get( 0 ) ) ) {
				throw new UnsupportedOperationException("Milvus does not support updates for multiple ids");
			}
			upsert.getData().get( 0 ).put( getPrimaryKey().getSelectionExpression(), renderValue( idsValues.get( 0 ) ) );
		}
		else {
			appendSql( " where " );
			final List<Runnable> operands = new ArrayList<>( 2 );
			final boolean group = restrictions != null && additionalRestrictions != null;
			for ( Predicate predicate : new Predicate[] { restrictions, additionalRestrictions } ) {
				if ( predicate != null ) {
					operands.add( () -> {
						if ( group ) {
							appendSql( OPEN_PARENTHESIS );
						}
						predicate.accept( this );
						if ( group ) {
							appendSql( CLOSE_PARENTHESIS );
						}
					} );
				}
			}
			renderJunction( true, operands );
		}
	}

	private String determineFilter() {
		final String filter = getSqlBuffer().toString();
		// Constants are folded while rendering, so a filter that is always true is nothing but the constant
		return ALWAYS_TRUE.equals( filter ) ? "" : filter;
	}

	/**
	 * The number of disjunctions around the predicate that is currently rendered.
	 */
	private int disjunctionDepth;

	/**
	 * Returns the constant predicate that the text represents, or {@code null} if it is something else.
	 */
	private static String constantPredicate(String text) {
		while ( text.length() > 2 && text.charAt( 0 ) == '(' && text.charAt( text.length() - 1 ) == ')' ) {
			text = text.substring( 1, text.length() - 1 );
		}
		return ALWAYS_TRUE.equals( text ) ? ALWAYS_TRUE : ALWAYS_FALSE.equals( text ) ? ALWAYS_FALSE : null;
	}

	/**
	 * Renders the operands of a conjunction or disjunction and folds constant predicates.
	 * An operand that doesn't affect the result is omitted, and the whole junction is replaced by the constant
	 * that determines its result, unless that would remove a parameter from the filter.
	 */
	private void renderJunction(boolean conjunction, List<Runnable> operands) {
		final StringBuilder buffer = getSqlBuffer();
		final int start = buffer.length();
		final String separator = conjunction ? " and " : " or ";
		final String neutralConstant = conjunction ? ALWAYS_TRUE : ALWAYS_FALSE;
		final String absorbingConstant = conjunction ? ALWAYS_FALSE : ALWAYS_TRUE;
		final boolean disjunction = !conjunction && operands.size() > 1;
		boolean empty = true;
		boolean absorbed = false;
		if ( disjunction ) {
			disjunctionDepth++;
		}
		try {
			for ( Runnable operand : operands ) {
				final int operandStart = buffer.length();
				if ( !empty ) {
					appendSql( separator );
				}
				final int textStart = buffer.length();
				operand.run();
				final String constant = constantPredicate( buffer.substring( textStart ) );
				if ( neutralConstant.equals( constant ) ) {
					buffer.setLength( operandStart );
					continue;
				}
				absorbed = absorbed || absorbingConstant.equals( constant );
				empty = false;
			}
		}
		finally {
			if ( disjunction ) {
				disjunctionDepth--;
			}
		}
		if ( empty ) {
			appendSql( neutralConstant );
		}
		else if ( absorbed && buffer.indexOf( "{", start ) == -1 ) {
			// Parameters are referred to through placeholders, which have to stay in the filter
			buffer.setLength( start );
			appendSql( absorbingConstant );
		}
	}

	@Override
	protected void renderJunction(Junction junction) {
		if ( junction.isEmpty() ) {
			return;
		}
		final Junction.Nature nature = junction.getNature();
		final List<Runnable> operands = new ArrayList<>( junction.getPredicates().size() );
		for ( Predicate predicate : junction.getPredicates() ) {
			// The and operator binds stronger, so only a disjunction within a conjunction needs parenthesis
			if ( predicate instanceof Junction operandJunction && nature == Junction.Nature.CONJUNCTION
					&& operandJunction.getNature() == Junction.Nature.DISJUNCTION ) {
				operands.add( () -> {
					appendSql( OPEN_PARENTHESIS );
					predicate.accept( this );
					appendSql( CLOSE_PARENTHESIS );
				} );
			}
			else {
				operands.add( () -> predicate.accept( this ) );
			}
		}
		renderJunction( nature == Junction.Nature.CONJUNCTION, operands );
	}

	@Override
	protected void renderGroupedPredicate(GroupedPredicate groupedPredicate) {
		final StringBuilder buffer = getSqlBuffer();
		final int start = buffer.length();
		super.renderGroupedPredicate( groupedPredicate );
		final String constant = constantPredicate( buffer.substring( start ) );
		if ( constant != null ) {
			buffer.setLength( start );
			appendSql( constant );
		}
	}

	/**
	 * A restriction that is not part of the filter, like a restriction on a vector distance, applies to all results,
	 * so it must be a top level conjunct.
	 */
	private void checkTopLevelConjunct(String restriction) {
		if ( disjunctionDepth > 0 || negationDepth > 0 ) {
			throw new UnsupportedOperationException(
					"Milvus only supports " + restriction + " as top level conjunct of a where clause" );
		}
	}

	@Override
	protected void renderComparison(Expression lhs, ComparisonOperator operator, Expression rhs) {
		DistanceFunctionKind distanceFunctionKind;
		if ( lhs instanceof FunctionExpression functionExpression
			&& (distanceFunctionKind = getDistanceFunctionKind( functionExpression )) != null ) {
			addVectorSearch( distanceFunctionKind, functionExpression );
			addVectorSearchPredicate( rhs, operator, distanceFunctionKind );
			appendSql( ALWAYS_TRUE );
		}
		else if ( rhs instanceof FunctionExpression functionExpression
			&& (distanceFunctionKind = getDistanceFunctionKind( functionExpression )) != null ) {
			addVectorSearch( distanceFunctionKind, functionExpression );
			addVectorSearchPredicate( lhs, operator.invert(), distanceFunctionKind );
			appendSql( ALWAYS_TRUE );
		}
		else {
			renderNullAwareComparison( lhs, operator, rhs );
		}
	}

	/**
	 * The number of negations around the predicate that is currently rendered.
	 */
	private int negationDepth;

	@Override
	protected void renderNegatedPredicate(NegatedPredicate negatedPredicate) {
		final StringBuilder buffer = getSqlBuffer();
		final int start = buffer.length();
		negationDepth++;
		try {
			super.renderNegatedPredicate( negatedPredicate );
		}
		finally {
			negationDepth--;
		}
		// The negation of a constant predicate is a constant predicate
		final String text = buffer.substring( start );
		final String constant = text.startsWith( "not(" ) ? constantPredicate( text.substring( "not".length() ) ) : null;
		if ( constant != null ) {
			buffer.setLength( start );
			appendSql( ALWAYS_TRUE.equals( constant ) ? ALWAYS_FALSE : ALWAYS_TRUE );
		}
	}

	/**
	 * Milvus can't compare with null, so a predicate that is known to evaluate to unknown is rendered as constant.
	 * Since a filter only matches when it is true, and a negation of unknown is unknown as well,
	 * the constant has to be false at the top level, which requires a true constant within a negation.
	 */
	private String unknownConstant() {
		return negationDepth % 2 == 0 ? ALWAYS_FALSE : ALWAYS_TRUE;
	}

	private static boolean isNullLiteral(Expression expression) {
		return expression instanceof Literal literal && literal.getLiteralValue() == null;
	}

	private String renderToString(Expression expression) {
		final int start = getSqlBuffer().length();
		expression.accept( this );
		final String text = getSqlBuffer().substring( start );
		getSqlBuffer().setLength( start );
		return text;
	}

	/**
	 * The position of the parameter if the text is nothing but a filter template parameter, or -1.
	 */
	private static int parameterPosition(String text) {
		if ( text.length() > 3 && text.startsWith( "{p" ) && text.charAt( text.length() - 1 ) == '}' ) {
			for ( int i = 2; i < text.length() - 1; i++ ) {
				if ( !Character.isDigit( text.charAt( i ) ) ) {
					return -1;
				}
			}
			return Integer.parseInt( text.substring( 2, text.length() - 1 ) );
		}
		return -1;
	}

	private void appendFilterFragment(
			int parameterPosition,
			MilvusFilterFragment.NullCondition nullCondition,
			String whenNull,
			String whenNotNull) {
		if ( !( milvusStatement instanceof AbstractMilvusFilterableStatement statement ) ) {
			// There is no filter that could depend on the value
			appendSql( whenNotNull );
			return;
		}
		List<MilvusFilterFragment> fragments = statement.getFilterFragments();
		if ( fragments == null ) {
			statement.setFilterFragments( fragments = new ArrayList<>() );
		}
		appendSql( MilvusFilterFragment.token( fragments.size() ) );
		fragments.add( new MilvusFilterFragment( parameterPosition, nullCondition, whenNull, whenNotNull ) );
	}

	private void renderNullAwareComparison(Expression lhs, ComparisonOperator operator, Expression rhs) {
		final boolean nullSafe = operator == ComparisonOperator.DISTINCT_FROM
				|| operator == ComparisonOperator.NOT_DISTINCT_FROM;
		if ( isNullLiteral( lhs ) || isNullLiteral( rhs ) ) {
			if ( !nullSafe ) {
				appendSql( unknownConstant() );
			}
			else if ( isNullLiteral( lhs ) && isNullLiteral( rhs ) ) {
				appendSql( operator == ComparisonOperator.NOT_DISTINCT_FROM ? ALWAYS_TRUE : ALWAYS_FALSE );
			}
			else {
				( isNullLiteral( lhs ) ? rhs : lhs ).accept( this );
				appendSql( operator == ComparisonOperator.NOT_DISTINCT_FROM ? " is null" : " is not null" );
			}
			return;
		}
		String lhsText = renderToString( lhs );
		String rhsText = renderToString( rhs );
		if ( parameterPosition( lhsText ) != -1 && parameterPosition( rhsText ) == -1 ) {
			// Normalize the comparison to have the parameter on the right hand side
			final String text = lhsText;
			lhsText = rhsText;
			rhsText = text;
			operator = operator.invert();
		}
		final int parameterPosition = parameterPosition( rhsText );
		final boolean rhsNeverNull = parameterPosition != -1 || rhs instanceof Literal;
		final String comparison = switch ( operator ) {
			case EQUAL -> lhsText + "==" + rhsText;
			case NOT_EQUAL -> lhsText + "!=" + rhsText;
			// The null-safe comparisons must never evaluate to unknown
			case NOT_DISTINCT_FROM -> rhsNeverNull
					? "(" + lhsText + " is not null and " + lhsText + "==" + rhsText + ")"
					: "((" + lhsText + " is null and " + rhsText + " is null) or ("
							+ lhsText + " is not null and " + rhsText + " is not null and " + lhsText + "==" + rhsText + "))";
			case DISTINCT_FROM -> rhsNeverNull
					? "(" + lhsText + " is null or " + lhsText + "!=" + rhsText + ")"
					: "((" + lhsText + " is null and " + rhsText + " is not null) or ("
							+ lhsText + " is not null and " + rhsText + " is null) or ("
							+ lhsText + " is not null and " + rhsText + " is not null and " + lhsText + "!=" + rhsText + "))";
			default -> lhsText + operator.sqlText() + rhsText;
		};
		if ( parameterPosition == -1 ) {
			appendSql( comparison );
		}
		else {
			// The value of the parameter might be null
			appendFilterFragment(
					parameterPosition,
					MilvusFilterFragment.NullCondition.NULL,
					switch ( operator ) {
						case NOT_DISTINCT_FROM -> lhsText + " is null";
						case DISTINCT_FROM -> lhsText + " is not null";
						default -> unknownConstant();
					},
					comparison
			);
		}
	}

	@Override
	protected void renderNullnessPredicate(NullnessPredicate nullnessPredicate) {
		final ColumnReference columnReference;
		if ( getDialect().getVersion().isSameOrAfter( 3 )
				|| (columnReference = nullnessPredicate.getExpression().getColumnReference()) == null
				|| columnReference.getExpressionType() == null
				|| !isVector( columnReference.getExpressionType().getJdbcType().getDefaultSqlTypeCode() ) ) {
			super.renderNullnessPredicate( nullnessPredicate );
		}
		else {
			// Before Milvus 3.0 vectors couldn't be null, so we can render a constant predicate instead
			if ( nullnessPredicate.isNegated() ) {
				appendSql( ALWAYS_TRUE );
			}
			else {
				appendSql( ALWAYS_FALSE );
			}
		}
	}

	private MilvusTypedValue determineDistanceFilterValue(
			DistanceFunctionKind distanceFunctionKind,
			DistanceFunctionKind.FloatOffset offset,
			JdbcParameter jdbcParameter,
			MilvusTypedValue literalValue) {
		if ( offset == null ) {
			return null;
		}
		final Function<Double, Float> valueTransformer = distanceFunctionKind.distanceFilterValueTransformer( offset );
		if ( jdbcParameter != null ) {
			// The list of parameter binders is read-only, so add a transforming binder as new parameter
			return new MilvusParameterValue( addParameterBinder( (JdbcParameter) distanceFunctionKind
					.wrapDistanceFilterParameterBinder( jdbcParameter.getParameterBinder(), valueTransformer ) ) );
		}
		else {
			return new MilvusNumberValue( valueTransformer.apply( ( (MilvusNumberValue) literalValue ).value().doubleValue() ) );
		}
	}

	private static JdbcParameter unwrapJdbcParameter(Expression expression) {
		if ( expression instanceof SqmParameterInterpretation interpretation ) {
			expression = interpretation.getResolvedExpression();
		}
		return expression instanceof JdbcParameter jdbcParameter ? jdbcParameter : null;
	}

	private MilvusTypedValue renderValue(Expression expression) {
		if ( isParameter( expression ) || expression instanceof ColumnWriteFragment columnWriteFragment
		&& columnWriteFragment.getParameters().size() == 1 ) {
			final String oldBuffer = getSqlBuffer().toString();
			getSqlBuffer().setLength( 0 );

			expression.accept( this );

			getSqlBuffer().setLength( 0 );
			getSqlBuffer().append( oldBuffer );
			return new MilvusParameterValue( getParameterBinders().size() );
		}
		else if ( expression instanceof ColumnWriteFragment columnWriteFragment ) {
			final JdbcType jdbcType = columnWriteFragment.getSqlTypedMapping().getJdbcMapping().getJdbcType();
			if ( jdbcType.isInteger() ) {
				return new MilvusNumberValue( Long.parseLong( columnWriteFragment.getFragment() ) );
			}
			else if ( jdbcType.isFloat() ) {
				return new MilvusNumberValue( Double.parseDouble( columnWriteFragment.getFragment() ) );
			}
			else if ( jdbcType.isNumber() ) {
				return new MilvusNumberValue( new BigDecimal( columnWriteFragment.getFragment() ) );
			}
			else if ( jdbcType.isString() ) {
				return new MilvusStringValue( QuotingHelper.unquoteStringLiteral( columnWriteFragment.getFragment() ) );
			}
			else {
				throw new IllegalArgumentException( "Unsupported jdbc type for literal value rendering: " + jdbcType );
			}
		}
		final Object literalValue = getLiteralValue( expression );
		if ( literalValue instanceof Number number ) {
			return new MilvusNumberValue( number );
		}
		else if ( literalValue instanceof Boolean bool ) {
			return new MilvusBooleanValue( bool );
		}
		else {
			return new MilvusStringValue( literalValue.toString() );
		}
	}

	@Override
	protected void renderCasted(Expression expression) {
		renderBoundParameter( (JdbcParameter) expression );
	}

	@Override
	protected void renderWrappedParameter(JdbcParameter jdbcParameter) {
		renderBoundParameter( jdbcParameter );
	}

	private void addParameterRegistration(int position) {
		Map<String, MilvusTypedValue> parameterRegistrations;
		if ( milvusStatement instanceof AbstractMilvusQuery query ) {
			parameterRegistrations = query.getFilterTemplateValues();
			if ( parameterRegistrations == null ) {
				query.setFilterTemplateValues( parameterRegistrations = new LinkedHashMap<>() );
			}
		}
		else if ( milvusStatement instanceof MilvusDelete delete ) {
			parameterRegistrations = delete.getFilterTemplateValues();
			if ( parameterRegistrations == null ) {
				delete.setFilterTemplateValues( parameterRegistrations = new LinkedHashMap<>() );
			}
		}
		else if ( milvusStatement instanceof MilvusInsertOrUpdate ) {
			// Insert/Update parameter positions are captured in #renderValue
			return;
		}
		else {
			throw new UnsupportedOperationException( "Unsupported statement: " + milvusStatement );
		}
		parameterRegistrations.put( "p" + position, new MilvusParameterValue( position ) );
	}

	@Override
	protected void renderParameterAsParameter(int position, JdbcParameter jdbcParameter) {
		renderFilterTemplateParameter( position );
	}

	private void renderFilterTemplateParameter(int position) {
		appendSql( "{p" );
		appendSql( position );
		appendSql( '}' );
		addParameterRegistration( position );
	}

	@Override
	protected void renderColumnWriteFragment(ColumnWriteFragment columnWriteFragment) {
		final Collection<ColumnValueParameter> parameters = columnWriteFragment.getParameters();
		if ( parameters.isEmpty() ) {
			super.renderColumnWriteFragment( columnWriteFragment );
		}
		else if ( parameters.size() > 1 || !columnWriteFragment.getFragment().equals( "?" )) {
			throw new UnsupportedOperationException( "Milvus only supports simple column write fragments, but got: " + columnWriteFragment.getFragment() );
		}
		else {
			simpleColumnWriteFragmentRendering( columnWriteFragment );
		}
	}

	@Override
	protected void renderInListPredicate(InListPredicate inListPredicate) {
		final List<Expression> allListExpressions = inListPredicate.getListExpressions();
		if ( allListExpressions.isEmpty() ) {
			appendSql( inListPredicate.isNegated() ? ALWAYS_TRUE : ALWAYS_FALSE );
			return;
		}
		// A null element can never match, and makes a negated predicate unknown
		final List<Expression> listExpressions = new ArrayList<>( allListExpressions.size() );
		for ( Expression listExpression : allListExpressions ) {
			if ( !isNullLiteral( listExpression ) ) {
				listExpressions.add( listExpression );
			}
		}
		if ( listExpressions.isEmpty() || inListPredicate.isNegated() && listExpressions.size() != allListExpressions.size() ) {
			appendSql( unknownConstant() );
			return;
		}

		Function<Expression, Expression> itemAccessor = Function.identity();
		final SqlTuple lhsTuple;
		if ( ( lhsTuple = SqlTupleContainer.getSqlTuple( inListPredicate.getTestExpression() ) ) != null ) {
			if ( lhsTuple.getExpressions().size() == 1 ) {
				// Special case for tuples with arity 1 as any DBMS supports scalar IN predicates
				itemAccessor = listExpression -> SqlTupleContainer.getSqlTuple( listExpression ).getExpressions().get( 0 );
			}
			else {
				final ComparisonOperator comparisonOperator = inListPredicate.isNegated() ?
						ComparisonOperator.NOT_EQUAL :
						ComparisonOperator.EQUAL;
				String separator = NO_SEPARATOR;
				appendSql( OPEN_PARENTHESIS );
				for ( Expression expression : listExpressions ) {
					appendSql( separator );
					emulateTupleComparison(
							lhsTuple.getExpressions(),
							SqlTupleContainer.getSqlTuple( expression ).getExpressions(),
							comparisonOperator,
							true
					);
					separator = " or ";
				}
				appendSql( CLOSE_PARENTHESIS );
				return;
			}
		}

		int bindValueCount = listExpressions.size();
		int bindValueCountWithPadding = bindValueCount;

		int inExprLimit = Integer.MAX_VALUE;

		if ( getSessionFactory().getSessionFactoryOptions().inClauseParameterPaddingEnabled() ) {
			bindValueCountWithPadding = addPadding( bindValueCount, inExprLimit );
		}

		final boolean parenthesis = !inListPredicate.isNegated()
									&& inExprLimit > 0 && listExpressions.size() > inExprLimit;
		if ( parenthesis ) {
			appendSql( OPEN_PARENTHESIS );
		}

		final int predicateStart = getSqlBuffer().length();
		inListPredicate.getTestExpression().accept( this );
		if ( inListPredicate.isNegated() ) {
			appendSql( " not" );
		}
		appendSql( " in " );
		if ( isAllParameters( listExpressions ) ) {
			// Milvus does not support parameters in the array of the IN predicate i.e. `x in [{p0}]`,
			// so we must transform the listExpressions, if they are all parameters, into a single array parameter
			final JdbcParameter firstParameter = getJdbcParameter( listExpressions.get( 0 ) );
			final BasicType<?> elementType = (BasicType<?>) firstParameter.getExpressionType().getSingleJdbcMapping();
			final TypeConfiguration typeConfiguration = getSessionFactory().getTypeConfiguration();
			final JavaTypeRegistry javaTypeRegistry = typeConfiguration.getJavaTypeRegistry();
			@SuppressWarnings("unchecked") final JavaType<Object[]> arrayJavaType =
					javaTypeRegistry.resolveArrayDescriptor( (Class<Object>) elementType.getJavaType() );
			final JdbcType arrayJdbcType = typeConfiguration.getJdbcTypeRegistry().resolveTypeConstructorDescriptor(
					SqlTypes.ARRAY,
					elementType.getJdbcType(),
					ColumnTypeInformation.EMPTY
			);
			final BasicType<Object[]> arrayType =
					typeConfiguration.getBasicTypeRegistry().resolve( arrayJavaType, arrayJdbcType );
			final JdbcParameter arrayParameter = new JdbcParameterImpl( arrayType );
			final int parameterPosition = addParameterBinder(
					arrayParameter,
					(statement, startPosition, jdbcParameterBindings, executionContext) -> {
						final Object[] array = new Object[listExpressions.size()];
						for ( int i = 0; i < listExpressions.size(); i++ ) {
							final JdbcParameter parameter = getJdbcParameter( listExpressions.get( i ) );
							final JdbcParameterBinding binding = jdbcParameterBindings.getBinding( parameter );
							if ( binding == null ) {
								throw new ExecutionException( "JDBC parameter value not bound - " + parameter );
							}
							array[i] = binding.getBindValue();
						}
						arrayType.getJdbcValueBinder().bind( statement, array, startPosition, executionContext.getSession() );
					}
			);
			renderParameterAsParameter( parameterPosition, arrayParameter );
			// The values might be null, which the driver removes from the array
			final String predicate = getSqlBuffer().substring( predicateStart );
			getSqlBuffer().setLength( predicateStart );
			appendFilterFragment(
					parameterPosition,
					inListPredicate.isNegated()
							? MilvusFilterFragment.NullCondition.ANY_NULL_ELEMENT
							: MilvusFilterFragment.NullCondition.NO_NON_NULL_ELEMENT,
					unknownConstant(),
					predicate
			);
		}
		else {
			appendSql( '[' );
			String separator = NO_SEPARATOR;

			final Iterator<Expression> iterator = listExpressions.iterator();
			Expression listExpression = null;
			int clauseItemNumber = 0;
			for ( int i = 0; i < bindValueCountWithPadding; i++, clauseItemNumber++ ) {
				if ( inExprLimit > 0 && inExprLimit == clauseItemNumber ) {
					clauseItemNumber = 0;
					appendInClauseSeparator( inListPredicate );
					separator = NO_SEPARATOR;
				}

				if ( iterator.hasNext() ) { // If the iterator is exhausted, reuse the last expression for padding.
					listExpression = itemAccessor.apply( iterator.next() );
				}
				// The only way for expression to be null is if listExpressions is empty,
				// but if that is the case the code takes an early exit.
				assert listExpression != null;

				appendSql( separator );
				listExpression.accept( this );
				separator = COMMA_SEPARATOR;

				// If we encounter an expression that is not a parameter or literal, we reset the inExprLimit and
				// bindValueMaxCount and just render through the in list expressions as they are without padding/splitting
				if ( !(listExpression instanceof JdbcParameter || listExpression instanceof SqmParameterInterpretation || listExpression instanceof Literal) ) {
					inExprLimit = 0;
					bindValueCountWithPadding = bindValueCount;
				}
			}

			appendSql( ']' );
		}
		if ( parenthesis ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	private static boolean isAllParameters(List<Expression> listExpressions) {
		for ( Expression listExpression : listExpressions ) {
			if ( !isParameter( listExpression ) ) {
				return false;
			}
		}
		return true;
	}

	private static JdbcParameter getJdbcParameter(Expression expression) {
		return expression instanceof SqmParameterInterpretation parameterInterpretation
				? (JdbcParameter) parameterInterpretation.getResolvedExpression()
				: (JdbcParameter) expression;
	}

	private void appendInClauseSeparator(InListPredicate inListPredicate) {
		appendSql( ']' );
		appendSql( inListPredicate.isNegated() ? " and " : " or " );
		inListPredicate.getTestExpression().accept( this );
		if ( inListPredicate.isNegated() ) {
			appendSql( " not" );
		}
		appendSql( " in [" );
	}

	private static int addPadding(int bindValueCount, int inExprLimit) {
		final int ceilingPowerOfTwo = MathHelper.ceilingPowerOfTwo( bindValueCount );
		if ( inExprLimit <= 0 || ceilingPowerOfTwo <= inExprLimit ) {
			return ceilingPowerOfTwo;
		}
		else {
			int numberOfInClauses = MathHelper.divideRoundingUp( bindValueCount, inExprLimit );
			int numberOfInClausesWithPadding = MathHelper.ceilingPowerOfTwo( numberOfInClauses );
			return numberOfInClausesWithPadding * inExprLimit;
		}
	}

	@Override
	protected void renderInArrayPredicate(InArrayPredicate inArrayPredicate) {
		inArrayPredicate.getTestExpression().accept( this );
		appendSql( " in " );
		inArrayPredicate.getArrayParameter().accept( this );
	}

	@Override
	protected void renderLikePredicateExpression(LikePredicate likePredicate) {
		if (!likePredicate.isCaseSensitive()) {
			throw new UnsupportedOperationException( "Case-insensitive LIKE is not supported by Milvus" );
		}
		final Expression pattern = likePredicate.getPattern();
		final Expression escapeCharacter = likePredicate.getEscapeCharacter();
		if ( isNullLiteral( pattern ) || escapeCharacter != null && isNullLiteral( escapeCharacter ) ) {
			appendSql( unknownConstant() );
			return;
		}
		final int predicateStart = getSqlBuffer().length();
		// Milvus has no "not like" operator, so the whole predicate is negated
		if ( likePredicate.isNegated() ) {
			appendSql( "not (" );
		}
		likePredicate.getMatchExpression().accept( this );
		appendSql( " like " );
		final JdbcParameter patternParameter = unwrapJdbcParameter( pattern );
		final JdbcParameter escapeParameter = escapeCharacter == null ? null : unwrapJdbcParameter( escapeCharacter );
		int patternParameterPosition = -1;
		if ( patternParameter != null || escapeParameter != null ) {
			if ( patternParameter == null && !( pattern instanceof Literal )
					|| escapeCharacter != null && escapeParameter == null && !( escapeCharacter instanceof Literal ) ) {
				throw new UnsupportedOperationException(
						"Milvus only supports literals and parameters as pattern and escape character for LIKE" );
			}
			final Object patternLiteral = patternParameter == null ? ( (Literal) pattern ).getLiteralValue() : null;
			final Object escapeLiteral = escapeCharacter == null || escapeParameter != null
					? null
					: ( (Literal) escapeCharacter ).getLiteralValue();
			final boolean hasEscape = escapeCharacter != null;
			// Milvus always uses the backslash as escape character, so translate the pattern when the values are bound
			final JdbcMapping patternMapping = pattern.getExpressionType().getSingleJdbcMapping();
			final JdbcParameter translatedParameter = new JdbcParameterImpl( patternMapping );
			patternParameterPosition = addParameterBinder(
					translatedParameter,
					(statement, startPosition, jdbcParameterBindings, executionContext) -> {
						final Object patternValue = patternParameter == null
								? patternLiteral
								: bindValue( jdbcParameterBindings, patternParameter );
						final Object escapeValue = escapeParameter == null
								? escapeLiteral
								: bindValue( jdbcParameterBindings, escapeParameter );
						//noinspection unchecked
						( (JdbcMapping) patternMapping ).getJdbcValueBinder().bind(
								statement,
								// A null pattern or escape character makes the predicate unknown
								patternValue == null || hasEscape && escapeValue == null
										? null
										: translateLikePattern(
												patternValue.toString(),
												hasEscape ? escapeValue.toString() : null
										),
								startPosition,
								executionContext.getSession()
						);
					}
			);
			renderParameterAsParameter( patternParameterPosition, translatedParameter );
		}
		else if ( escapeCharacter == null ) {
			renderBackslashEscapedLikePattern( pattern, null, false );
		}
		else if ( pattern instanceof Literal patternLiteral && patternLiteral.getLiteralValue() != null
				&& escapeCharacter instanceof Literal escapeLiteral && escapeLiteral.getLiteralValue() != null ) {
			// Milvus always uses the backslash as escape character, so translate the pattern
			appendBackslashEscapedLikePattern(
					patternLiteral.getLiteralValue().toString(),
					escapeLiteral.getLiteralValue().toString()
			);
		}
		else {
			throw new UnsupportedOperationException(
					"Milvus only supports literals and parameters as pattern and escape character for LIKE" );
		}
		if ( likePredicate.isNegated() ) {
			appendSql( CLOSE_PARENTHESIS );
		}
		if ( patternParameterPosition != -1 ) {
			// A null pattern or escape character makes the predicate unknown
			final String predicate = getSqlBuffer().substring( predicateStart );
			getSqlBuffer().setLength( predicateStart );
			appendFilterFragment(
					patternParameterPosition,
					MilvusFilterFragment.NullCondition.NULL,
					unknownConstant(),
					predicate
			);
		}
	}

	private static Object bindValue(JdbcParameterBindings jdbcParameterBindings, JdbcParameter parameter) {
		final JdbcParameterBinding binding = jdbcParameterBindings.getBinding( parameter );
		if ( binding == null ) {
			throw new ExecutionException( "JDBC parameter value not bound - " + parameter );
		}
		return binding.getBindValue();
	}

	/**
	 * Translates a LIKE pattern to the pattern syntax of Milvus, in which the backslash is the escape character.
	 */
	private static String translateLikePattern(String pattern, String escape) {
		if ( escape != null && escape.length() != 1 ) {
			throw new UnsupportedOperationException( "The escape character for LIKE must be a single character" );
		}
		// Without an escape character, there is nothing to escape but the backslash itself
		final char escapeCharacter = escape == null ? '\\' : escape.charAt( 0 );
		final StringBuilder translated = new StringBuilder( pattern.length() + 8 );
		for ( int i = 0; i < pattern.length(); i++ ) {
			final char c = pattern.charAt( i );
			if ( escape != null && c == escapeCharacter && escapeCharacter != '\\' ) {
				if ( ++i == pattern.length() ) {
					throw new IllegalArgumentException( "The LIKE pattern must not end with the escape character" );
				}
				final char escaped = pattern.charAt( i );
				if ( escaped == '%' || escaped == '_' || escaped == '\\' ) {
					translated.append( '\\' );
				}
				translated.append( escaped );
			}
			else if ( c == '\\' && ( escape == null || escapeCharacter != '\\' ) ) {
				// A backslash is an ordinary character of the pattern
				translated.append( "\\\\" );
			}
			else {
				translated.append( c );
			}
		}
		return translated.toString();
	}

	private void appendBackslashEscapedLikePattern(String pattern, String escape) {
		final String translated = translateLikePattern( pattern, escape );
		// The pattern is a string literal in which the backslash is the escape character as well
		appendSql( '\'' );
		for ( int i = 0; i < translated.length(); i++ ) {
			final char c = translated.charAt( i );
			if ( c == '\'' || c == '\\' ) {
				appendSql( '\\' );
			}
			appendSql( c );
		}
		appendSql( '\'' );
	}

	@Override
	protected void renderBinaryArithmeticExpression(BinaryArithmeticExpression arithmeticExpression) {
		appendSql( OPEN_PARENTHESIS );
		renderArithmeticOperand( arithmeticExpression.getLeftHandOperand() );
		appendSql( arithmeticExpression.getOperator().getOperatorSqlTextString() );
		renderArithmeticOperand( arithmeticExpression.getRightHandOperand() );
		appendSql( CLOSE_PARENTHESIS );
	}

	@Override
	protected void renderBetweenPredicate(BetweenPredicate betweenPredicate) {
		final Expression expression = betweenPredicate.getExpression();
		final DistanceFunctionKind distanceFunctionKind;
		if ( expression instanceof FunctionExpression functionExpression
			&& (distanceFunctionKind = getDistanceFunctionKind( functionExpression )) != null ) {
			addVectorSearch( distanceFunctionKind, functionExpression );
			addVectorSearchPredicate(
					betweenPredicate.getLowerBound(),
					ComparisonOperator.GREATER_THAN_OR_EQUAL,
					distanceFunctionKind
			);
			addVectorSearchPredicate(
					betweenPredicate.getUpperBound(),
					ComparisonOperator.LESS_THAN_OR_EQUAL,
					distanceFunctionKind
			);
			appendSql( ALWAYS_TRUE );
			return;
		}

		if ( betweenPredicate.isNegated() ) {
			appendSql( "not(" );
		}
		expression.accept( this );
		appendSql( ">=" );
		betweenPredicate.getLowerBound().accept( this );
		appendSql( " and " );
		expression.accept( this );
		appendSql( "<=" );
		betweenPredicate.getUpperBound().accept( this );
		if ( betweenPredicate.isNegated() ) {
			appendSql( CLOSE_PARENTHESIS );
		}
	}

	private boolean isArrayExpression( Expression expression ) {
		return expression instanceof JdbcParameter parameter && parameter.getExpressionType()
				.getSingleJdbcMapping() instanceof BasicPluralType<?, ?>;
	}

	private List<Expression> determineIdValues(Predicate predicate, boolean required) {
		final List<Expression> idsValues;
		final Expression lhs;
		// Only positive predicates (=, IS NOT DISTINCT FROM, IN) can be transformed to an id list lookup.
		// Negated variants (<>, IS DISTINCT FROM, NOT IN) have to be rendered as a regular filter.
		final boolean idLookup;
		if ( predicate instanceof ComparisonPredicate comparisonPredicate ) {
			lhs = comparisonPredicate.getLeftHandExpression();
			idsValues = List.of( comparisonPredicate.getRightHandExpression() );
			idLookup = switch ( comparisonPredicate.getOperator() ) {
				case EQUAL, NOT_DISTINCT_FROM -> true;
				default -> false;
			};
		}
		else if ( predicate instanceof InListPredicate inListPredicate ) {
			lhs = inListPredicate.getTestExpression();
			idsValues = inListPredicate.getListExpressions();
			idLookup = !inListPredicate.isNegated();
		}
		else if ( predicate instanceof InArrayPredicate inArrayPredicate ) {
			lhs = inArrayPredicate.getTestExpression();
			idsValues = List.of( inArrayPredicate.getArrayParameter() );
			idLookup = !inArrayPredicate.isNegated();
		}
		else {
			if ( !required ) {
				return null;
			}
			throw new UnsupportedOperationException( "Unsupported predicate type for by id predicate: " + predicate );
		}
		if ( !idLookup ) {
			if ( required ) {
				throw new UnsupportedOperationException( "Unsupported operator for by id predicate: " + predicate );
			}
			return null;
		}
		final ColumnReference columnReference = lhs.getColumnReference();
		if ( columnReference == null || !isPrimaryKey( columnReference ) ){
			if ( required ) {
				throw new UnsupportedOperationException(
						"Unsupported LHS expression type for by id predicate: " + predicate );
			}
			else {
				return null;
			}
		}
		else {
			return idsValues;
		}
	}

	private boolean isPrimaryKey(ColumnReference columnReference) {
		final Statement statement = getCurrentStatement();
		final SelectableMapping primaryKey;
		if ( statement instanceof SelectStatement selectStatement ) {
			final List<TableGroup> roots = selectStatement.getQuerySpec().getFromClause().getRoots();
			assert roots.size() == 1;
			primaryKey = roots.get( 0 ).findTableReference( columnReference.getQualifier() ) != null
					? findPrimaryKey( roots.get( 0 ).getModelPart() )
					: null;
		}
		else if ( statement instanceof MutationStatement mutationStatement ) {
			final String targetAlias = mutationStatement.getTargetTable().getIdentificationVariable();
			primaryKey = targetAlias.equals( columnReference.getQualifier() )
					? findPrimaryKey( ((LegacyMutationTarget<?>) mutationStatement.getMutationTarget()).getTargetPart() )
					: null;
		}
		else {
			throw new UnsupportedOperationException( "Unsupported statement type: " + statement );
		}
		return primaryKey != null && primaryKey.getSelectionExpression().equals( columnReference.getColumnExpression() );
	}

	private SelectableMapping getPrimaryKey() {
		final Statement statement = getCurrentStatement();
		final ModelPartContainer targetPart;
		if ( statement instanceof SelectStatement selectStatement ) {
			final List<TableGroup> roots = selectStatement.getQuerySpec().getFromClause().getRoots();
			assert roots.size() == 1;
			final TableGroup tableGroup = roots.get( 0 );
			targetPart = tableGroup.getModelPart();
		}
		else if ( statement instanceof MutationStatement mutationStatement ) {
			targetPart = ((LegacyMutationTarget<?>) mutationStatement.getMutationTarget()).getTargetPart();
		}
		else {
			throw new UnsupportedOperationException( "Unsupported statement type: " + statement );
		}
		final SelectableMapping primaryKey = findPrimaryKey( targetPart );
		if ( primaryKey == null ) {
			throw new UnsupportedOperationException( "Couldn't determine primary key for model part: " + targetPart );
		}
		return primaryKey;
	}

	private SelectableMapping findPrimaryKey(ModelPartContainer targetPart) {
		final EntityMappingType entityMappingType = targetPart.asEntityMappingType();
		final ValuedModelPart identifierMapping =
				entityMappingType == null
						? ((PluralAttributeMapping) targetPart).getIdentifierDescriptor()
						: entityMappingType.getIdentifierMapping();
		if ( identifierMapping == null ) {
			return null;
		}
		else {
			assert identifierMapping.getJdbcTypeCount() == 1;
			return identifierMapping.getSelectable( 0 );
		}
	}

	protected void visitGroupByClause(QuerySpec querySpec) {
		final List<Expression> partitionExpressions = querySpec.getGroupByClauseExpressions();
		if ( !partitionExpressions.isEmpty() ) {
			if ( partitionExpressions.size() != 1 ) {
				throw new UnsupportedOperationException( "Multiple GROUP BY clause elements are not supported by Milvus" );
			}
			withClause(
					Clause.GROUP,
					() -> visitPartitionExpressions( partitionExpressions, SelectItemReferenceStrategy.EXPRESSION )
			);
		}
	}

	@Override
	protected void renderPartitionItem(Expression expression) {
		final MilvusSearch milvusSearch = (MilvusSearch) milvusStatement;
		final ColumnReference columnReference = expression.getColumnReference();
		if ( columnReference != null ) {
			milvusSearch.setGroupByFieldName( columnReference.getColumnExpression() );
		}
		else {
			throw new UnsupportedOperationException("Only column references are supported by Milvus in the GROUP BY clause");
		}
	}


	@Override
	protected void renderOffset(Expression offsetExpression, boolean renderOffsetRowsKeyword) {
		withClause( Clause.OFFSET, () -> {
			renderOffsetExpression( offsetExpression );
		} );
	}

	@Override
	protected void renderFetch(Expression fetchExpression, Expression offsetExpressionToAdd, FetchClauseType fetchClauseType) {
		if ( fetchClauseType != null && fetchClauseType != FetchClauseType.ROWS_ONLY ) {
			throw new UnsupportedOperationException( "Fetch clause " + fetchClauseType + " is not supported by Milvus" );
		}
		withClause( Clause.FETCH, () -> {
			renderFetchExpression( fetchExpression );
		} );
	}

	@Override
	protected void renderOffsetExpression(Expression offsetExpression) {
		final AbstractMilvusQuery milvusQuery = (AbstractMilvusQuery) milvusStatement;
		final Number offset = getLiteralValue( offsetExpression );
		milvusQuery.setOffset( offset.longValue() );
	}

	@Override
	protected void renderFetchExpression(Expression fetchExpression) {
		final AbstractMilvusQuery milvusQuery = (AbstractMilvusQuery) milvusStatement;
		final Number limit = getLiteralValue( fetchExpression );
		milvusQuery.setLimit( limit.longValue() );
	}

	@Override
	protected LockStrategy determineLockingStrategy(QuerySpec querySpec, Locking.FollowOn followOnStrategy) {
		// Force the locking clause so we can error out early
		return LockStrategy.CLAUSE;
	}

	@Override
	protected void renderSelectClause(SelectClause selectClause) {
		if ( selectClause.isDistinct() ) {
			throw new UnsupportedOperationException( "Distinct clause is not supported by Milvus" );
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

		final AbstractMilvusQuery milvusQuery = (AbstractMilvusQuery) milvusStatement;
		final ColumnReference columnReference = expression.getColumnReference();
		final DistanceFunctionKind distanceFunctionKind;
		if ( columnReference != null ) {
//			final QuerySpec querySpec = (QuerySpec) getCurrentQueryPart();
//			final TableGroup tableGroup = querySpec.getFromClause().getRoots().get( 0 );
//			if ( tableGroup.findTableReference( columnReference.getQualifier() ) == null ) {
//				throw new UnsupportedOperationException(
//						"Only column references are supported by Milvus in the SELECT clause" );
//			}
			if ( milvusQuery.getOutputFields() == null ) {
				milvusQuery.setOutputFields( new ArrayList<>() );
			}
			milvusQuery.getOutputFields().add( columnReference.getColumnExpression() );
		}
		else if ( expression instanceof FunctionExpression functionExpression
				&& (distanceFunctionKind = getDistanceFunctionKind( functionExpression )) != null ) {
			final QuerySpec querySpec = (QuerySpec) getCurrentQueryPart();
			if ( querySpec.hasSortSpecifications() ) {
				for ( SortSpecification sortSpecification : querySpec.getSortSpecifications() ) {
					final Expression sortExpression = resolveAliasedExpression( sortSpecification.getSortExpression() );

					final DistanceFunctionKind sortDistanceFunctionKind;
					if ( sortExpression instanceof FunctionExpression sortFunction
						&& (sortDistanceFunctionKind = getDistanceFunctionKind( sortFunction )) != null ) {
						if ( sortDistanceFunctionKind != distanceFunctionKind ) {
							throw new UnsupportedOperationException("Only one distance function may be used by a query in Milvus");
						}
					}
				}
			}
			if ( milvusQuery.getOutputFields() == null ) {
				milvusQuery.setOutputFields( new ArrayList<>() );
			}
			if ( distanceFunctionKind == DistanceFunctionKind.COSINE ) {
				milvusQuery.getOutputFields().add( MilvusHelper.COSINE_DISTANCE_FIELD );
			}
			else if ( distanceFunctionKind == DistanceFunctionKind.EUCLIDEAN ) {
				milvusQuery.getOutputFields().add( MilvusHelper.EUCLIDEAN_DISTANCE_FIELD );
			}
			else if ( distanceFunctionKind == DistanceFunctionKind.NEGATIVE_INNER_PRODUCT ) {
				milvusQuery.getOutputFields().add( MilvusHelper.NEGATIVE_IP_DISTANCE_FIELD );
			}
			else {
				milvusQuery.getOutputFields().add( MilvusHelper.DISTANCE_FIELD );
			}
			addVectorSearch( distanceFunctionKind, functionExpression );
		}
		else if ( getDialect().getVersion().isSameOrAfter( 3 )
				&& expression instanceof AggregateFunctionExpression functionExpression
				&& SUPPORTED_AGGREGATE_FUNCTIONS.contains( functionExpression.getFunctionName() ) ) {

			if ( milvusQuery.getOutputFields() == null ) {
				milvusQuery.setOutputFields( new ArrayList<>() );
			}
			expression.accept( this );
			milvusQuery.getOutputFields().add( getSqlBuffer().toString() );
			getSqlBuffer().setLength( 0 );
		}
		else {
			throw new UnsupportedOperationException("Only column references are supported by Milvus in the SELECT clause");
		}
	}

	private FunctionExpression appliedVectorSearchFunction;

	private void addVectorSearch(DistanceFunctionKind distanceFunctionKind, FunctionExpression functionExpression) {
		ColumnReference vectorColumn;
		if ( !(functionExpression.getArguments().get( 0 ) instanceof BasicValuedPathInterpretation<?> basicPath)
			|| ( vectorColumn = basicPath.getColumnReference() ) == null ) {
			throw new UnsupportedOperationException( "Vector search only works on column in Milvus" );
		}
		final Expression vectorParameter = (Expression) functionExpression.getArguments().get( 1 );
		if ( functionExpression == appliedVectorSearchFunction ) {
			// Already applied this vector search e.g. for the order by clause, which refers to a select item
			return;
		}
		appliedVectorSearchFunction = functionExpression;
		final MilvusTypedValue vectorTypedValue = renderValue( vectorParameter );
		final MilvusSearchRequest milvusSearch;
		if ( milvusStatement instanceof MilvusSearch search ) {
			if ( search.getAnnsField() != null ) {
				if ( vectorColumn.getColumnExpression().equals( search.getAnnsField() )
					&& isVectorEqual( search.getData().get( 0 ), vectorTypedValue ) ) {
					// Already applied this vector search
					return;
				}
				else {
					// todo (milvus): actually, this isn't really safe. need hoisting
					//  with hoisting, support for partition searches can also be easily implemented
					final MilvusHybridSearch hybridSearch = new MilvusHybridSearch( search );
					final MilvusHybridAnnSearch searchRequest = new MilvusHybridAnnSearch();
					hybridSearch.getSearches().add( searchRequest );
					milvusSearch = searchRequest;
					milvusStatement = hybridSearch;
				}
			}
			else {
				milvusSearch = search;
			}
		}
		else if ( milvusStatement instanceof MilvusHybridSearch search ) {
			final MilvusHybridAnnSearch searchRequest = new MilvusHybridAnnSearch();
			search.getSearches().add( searchRequest );
			milvusSearch = searchRequest;
		}
		else if ( milvusStatement instanceof MilvusQuery query ) {
			assert query.getIds() == null || query.getIds().isEmpty();
			milvusSearch = new MilvusSearch( query );
			milvusStatement = (MilvusStatementDefinition) milvusSearch;
		}
		else {
			throw new UnsupportedOperationException( "Vector search only works for select queries in Milvus" );
		}

		if ( vectorTypedValue instanceof MilvusParameterValue parameterValue ) {
			// There is no need for adding the vector as filter template value,
			// since it won't appear in the filter anyway
			((AbstractMilvusQuery) milvusStatement).getFilterTemplateValues()
					.remove( "p" + parameterValue.position() );
		}
		milvusSearch.setMetricType( distanceFunctionKind.getMetricType() );
		milvusSearch.setAnnsField( vectorColumn.getColumnExpression() );
		milvusSearch.setData( List.of( vectorTypedValue ) );
		// Default the topK to the maximum possible value since it is required for ANN search
		milvusSearch.setTopK( 16384 );
	}

	private boolean isVectorEqual(MilvusTypedValue existingTypedValue, MilvusTypedValue newTypedValue) {
		// Only support parameters for now
		final MilvusParameterValue existingParameter = (MilvusParameterValue) existingTypedValue;
		final MilvusParameterValue newParameter = (MilvusParameterValue) newTypedValue;
		// The binder also is the parameter
		final JdbcParameter existingJdbcParameter = (JdbcParameter) getParameterBinders().get( existingParameter.index() );
		final JdbcParameter newJdbcParameter = (JdbcParameter) getParameterBinders().get( newParameter.index() );
		return existingJdbcParameter.getParameterId() != null
			&& existingJdbcParameter.getParameterId().equals( newJdbcParameter.getParameterId() );
	}

	private void addVectorSearchPredicate(Expression expression, ComparisonOperator operator, DistanceFunctionKind distanceFunctionKind) {
		checkTopLevelConjunct( "a restriction on a vector distance" );
		final MilvusSearchRequest searchRequest;
		if ( milvusStatement instanceof MilvusHybridSearch hybridSearch ) {
			searchRequest = hybridSearch.getSearches().get( hybridSearch.getSearches().size() - 1 );
		}
		else {
			searchRequest = (MilvusSearch) milvusStatement;
		}
		Map<String, MilvusTypedValue> searchParams = searchRequest.getSearchParams();
		if ( searchParams == null ) {
			searchRequest.setSearchParams( searchParams = new HashMap<>( 2 ) );
		}
		// Parameters must not be rendered as regular parameter, because the distance filters need transformed values,
		// which are bound through dedicated parameter binders
		final JdbcParameter jdbcParameter = unwrapJdbcParameter( expression );
		final MilvusTypedValue literalValue = jdbcParameter == null ? renderValue( expression ) : null;
		// Have to invert the operator for COSINE distance, because Milvus uses COSINE similarity which is the opposite
		// of COSINE distance i.e. similarity 0 in the range [0..2] has a score of 1,
		// whereas distance 1 in the range [-1..1] has a score of 1.
		final ComparisonOperator op = distanceFunctionKind == DistanceFunctionKind.COSINE ? operator.invert() : operator;
		final MilvusTypedValue radius = determineDistanceFilterValue(
				distanceFunctionKind,
				distanceFunctionKind.determineRadiusOffset( op ),
				jdbcParameter,
				literalValue
		);
		final MilvusTypedValue rangeFilter = determineDistanceFilterValue(
				distanceFunctionKind,
				distanceFunctionKind.determineRangeFilterOffset( op ),
				jdbcParameter,
				literalValue
		);
		if ( radius != null ) {
			searchParams.put( "radius", radius );
		}
		else {
			searchParams.put( "radius", new MilvusNumberValue( switch ( distanceFunctionKind ) {
				case COSINE, INNER_PRODUCT, NEGATIVE_INNER_PRODUCT -> -Double.MAX_VALUE;
				default -> Double.MAX_VALUE;
			} ) );
		}
		if ( rangeFilter != null ) {
			searchParams.put( "range_filter", rangeFilter );
		}
	}

	private DistanceFunctionKind getDistanceFunctionKind(FunctionExpression functionExpression) {
		return switch ( functionExpression.getFunctionName() ) {
			case "cosine_distance" -> DistanceFunctionKind.COSINE;
			case "euclidean_distance" -> DistanceFunctionKind.EUCLIDEAN;
			case "euclidean_squared_distance" -> DistanceFunctionKind.EUCLIDEAN_SQUARED;
			case "inner_product" -> DistanceFunctionKind.INNER_PRODUCT;
			case "negative_inner_product" -> DistanceFunctionKind.NEGATIVE_INNER_PRODUCT;
			case "hamming_distance" -> DistanceFunctionKind.HAMMING;
			case "jaccard_distance" -> DistanceFunctionKind.JACCARD;
			default -> null;
		};
	}

	enum DistanceFunctionKind {
		COSINE,
		EUCLIDEAN,
		EUCLIDEAN_SQUARED,
		INNER_PRODUCT,
		NEGATIVE_INNER_PRODUCT,
		HAMMING,
		JACCARD;

		public SortDirection getDefaultOrder() {
			return switch ( this ) {
				case INNER_PRODUCT -> SortDirection.DESCENDING;
				// Actually, Milvus returns cosine similarity in descending order,
				// but we work with cosine distance in HQL, which has a better score the lower the value,
				// hence ascending order. Note that the driver has to calculate the distance based on similarity later
				case EUCLIDEAN, EUCLIDEAN_SQUARED, HAMMING, JACCARD, COSINE, NEGATIVE_INNER_PRODUCT -> SortDirection.ASCENDING;
			};
		}

		public IndexParam.MetricType getMetricType() {
			return switch ( this ) {
				case COSINE -> IndexParam.MetricType.COSINE;
				case EUCLIDEAN, EUCLIDEAN_SQUARED -> IndexParam.MetricType.L2;
				case HAMMING -> IndexParam.MetricType.HAMMING;
				case INNER_PRODUCT, NEGATIVE_INNER_PRODUCT -> IndexParam.MetricType.IP;
				case JACCARD -> IndexParam.MetricType.JACCARD;
			};
		}

		Function<Double, Float> distanceFilterValueTransformer(FloatOffset offset) {
			// For some metrics, the radius or range_filter values must be transformed to match the Milvus value range,
			// since they are passed in with the distance value range of the respective metric.
			return switch ( this ) {
				// Cosine distance is in the range [0..2] with 0 being a perfect match,
				// whereas Milvus requires a similarity value in the range [-1..1] with 1 being a perfect match,
				// so transform the distance to similarity with `1 - distance`
				case COSINE -> distance -> offset.apply( 1D - distance );
				// Emulate negative inner product by flipping the sign
				case NEGATIVE_INNER_PRODUCT -> distance -> -(offset.apply(distance ));
				// In Milvus, the euclidean distance is always squared, so square the square root distance value
				case EUCLIDEAN -> distance -> offset.apply( Math.pow(distance, 2D) );
				default -> offset::apply;
			};
		}

		JdbcParameterBinder wrapDistanceFilterParameterBinder(JdbcParameterBinder jdbcParameterBinder, Function<Double, Float> valueTransformer) {
			if ( valueTransformer != null ) {
				if ( jdbcParameterBinder instanceof SqlTypedMappingJdbcParameter parameter ) {
					return new TransformingSqlTypedMappingJdbcParameter( parameter, valueTransformer );
				}
				else {
					return new TransformingJdbcParameter( (JdbcParameter) jdbcParameterBinder, valueTransformer );
				}
			}
			else {
				return jdbcParameterBinder;
			}
		}

		public FloatOffset determineRadiusOffset(ComparisonOperator operator) {
			// See https://milvus.io/docs/range-search.md
			final FloatOffset offset = switch ( operator ) {
				case NOT_EQUAL, DISTINCT_FROM -> throw new UnsupportedOperationException("Milvus does not support unequal operator for distance");
				case EQUAL, NOT_DISTINCT_FROM -> switch ( this ) {
					case INNER_PRODUCT, NEGATIVE_INNER_PRODUCT, COSINE -> FloatOffset.PREVIOUS;
					default -> FloatOffset.NEXT;
				};
				case GREATER_THAN -> switch ( this ) {
					case INNER_PRODUCT, NEGATIVE_INNER_PRODUCT, COSINE -> FloatOffset.ZERO;
					default -> null;
				};
				case GREATER_THAN_OR_EQUAL -> switch ( this ) {
					case INNER_PRODUCT, NEGATIVE_INNER_PRODUCT, COSINE -> FloatOffset.PREVIOUS;
					default -> null;
				};
				case LESS_THAN -> switch ( this ) {
					case INNER_PRODUCT, NEGATIVE_INNER_PRODUCT, COSINE -> null;
					default -> FloatOffset.ZERO;
				};
				case LESS_THAN_OR_EQUAL -> switch ( this ) {
					case INNER_PRODUCT, NEGATIVE_INNER_PRODUCT, COSINE -> null;
					default -> FloatOffset.PREVIOUS;
				};
			};
			return offset;
		}

		public FloatOffset determineRangeFilterOffset(ComparisonOperator operator) {
			// See https://milvus.io/docs/range-search.md
			final FloatOffset offset = switch ( operator ) {
				case NOT_EQUAL, DISTINCT_FROM -> throw new UnsupportedOperationException("Milvus does not support unequal operator for distance");
				case EQUAL, NOT_DISTINCT_FROM -> FloatOffset.ZERO;
				case GREATER_THAN -> switch ( this ) {
					case INNER_PRODUCT, NEGATIVE_INNER_PRODUCT, COSINE -> null;
					default -> FloatOffset.NEXT;
				};
				case GREATER_THAN_OR_EQUAL -> switch ( this ) {
					case INNER_PRODUCT, NEGATIVE_INNER_PRODUCT, COSINE -> null;
					default -> FloatOffset.ZERO;
				};
				case LESS_THAN -> switch ( this ) {
					case INNER_PRODUCT, NEGATIVE_INNER_PRODUCT, COSINE -> FloatOffset.NEXT;
					default -> null;
				};
				case LESS_THAN_OR_EQUAL -> switch ( this ) {
					case INNER_PRODUCT, NEGATIVE_INNER_PRODUCT, COSINE -> FloatOffset.ZERO;
					default -> null;
				};
			};
			return offset;
		}

		enum FloatOffset {
			ZERO,
			NEXT,
			PREVIOUS;

			public float apply(double f) {
				return switch ( this ) {
					case ZERO -> (float) f;
					case NEXT -> Math.nextUp( (float) f );
					case PREVIOUS -> Math.nextDown( (float) f );
				};
			}
		}

		private static class TransformingJdbcParameter extends AbstractJdbcParameter {
			private final JdbcParameter parameter;
			private final Function<Double, Float> valueTransformer;

			public TransformingJdbcParameter(JdbcParameter parameter, Function<Double, Float> valueTransformer) {
				super( parameter.getExpressionType().getSingleJdbcMapping(), parameter.getParameterId() );
				this.parameter = parameter;
				this.valueTransformer = valueTransformer;
			}

			@Override
			public void bindParameterValue(
					PreparedStatement statement,
					int startPosition,
					JdbcParameterBindings jdbcParamBindings,
					ExecutionContext executionContext) throws SQLException {
				final var binding = jdbcParamBindings.getBinding( parameter );
				if ( binding == null ) {
					throw new ExecutionException( "JDBC parameter value not bound - " + parameter );
				}

				final var jdbcMapping = jdbcMapping( executionContext, binding );
				//noinspection unchecked
				jdbcMapping.getJdbcValueBinder().bind(
						statement,
						(double) valueTransformer.apply( ((Number) binding.getBindValue()).doubleValue() ),
						startPosition,
						executionContext.getSession()
				);
			}

			private JdbcMapping jdbcMapping(ExecutionContext executionContext, JdbcParameterBinding binding) {
				JdbcMapping jdbcMapping = binding.getBindType();

				if ( jdbcMapping == null ) {
					jdbcMapping = getJdbcMapping();
				}

				// If the parameter type is not known from the context i.e. null or Object, infer it from the bind value
				if ( jdbcMapping == null || jdbcMapping.getMappedJavaType().getJavaTypeClass() == Object.class ) {
					jdbcMapping = guessBindType( executionContext, binding.getBindValue(), jdbcMapping );
				}

				if ( jdbcMapping == null ) {
					throw new ExecutionException( "No JDBC mapping could be inferred for parameter - " + this );
				}

				return jdbcMapping;
			}

			private JdbcMapping guessBindType(ExecutionContext executionContext, Object bindValue, JdbcMapping jdbcMapping) {
				if ( bindValue == null && jdbcMapping != null ) {
					return jdbcMapping;
				}
				else {
					final var parameterType =
							executionContext.getSession().getFactory().getMappingMetamodel()
									.resolveParameterBindType( bindValue );
					return parameterType instanceof JdbcMapping ? (JdbcMapping) parameterType : null;
				}
			}
		}

		private static class TransformingSqlTypedMappingJdbcParameter extends SqlTypedMappingJdbcParameter {
			private final SqlTypedMappingJdbcParameter parameter;
			private final Function<Double, Float> valueTransformer;

			public TransformingSqlTypedMappingJdbcParameter(SqlTypedMappingJdbcParameter parameter, Function<Double, Float> valueTransformer) {
				super( parameter.getSqlTypedMapping(), parameter.getParameterId() );
				this.parameter = parameter;
				this.valueTransformer = valueTransformer;
			}

			@Override
			public void bindParameterValue(
					PreparedStatement statement,
					int startPosition,
					JdbcParameterBindings jdbcParamBindings,
					ExecutionContext executionContext) throws SQLException {
				final var binding = jdbcParamBindings.getBinding( parameter );
				if ( binding == null ) {
					throw new ExecutionException( "JDBC parameter value not bound - " + parameter );
				}

				final var jdbcMapping = jdbcMapping( executionContext, binding );
				//noinspection unchecked
				jdbcMapping.getJdbcValueBinder().bind(
						statement,
						(double) valueTransformer.apply( ((Number) binding.getBindValue()).doubleValue() ),
						startPosition,
						executionContext.getSession()
				);
			}

			private JdbcMapping jdbcMapping(ExecutionContext executionContext, JdbcParameterBinding binding) {
				JdbcMapping jdbcMapping = binding.getBindType();

				if ( jdbcMapping == null ) {
					jdbcMapping = getJdbcMapping();
				}

				// If the parameter type is not known from the context i.e. null or Object, infer it from the bind value
				if ( jdbcMapping == null || jdbcMapping.getMappedJavaType().getJavaTypeClass() == Object.class ) {
					jdbcMapping = guessBindType( executionContext, binding.getBindValue(), jdbcMapping );
				}

				if ( jdbcMapping == null ) {
					throw new ExecutionException( "No JDBC mapping could be inferred for parameter - " + this );
				}

				return jdbcMapping;
			}

			private JdbcMapping guessBindType(ExecutionContext executionContext, Object bindValue, JdbcMapping jdbcMapping) {
				if ( bindValue == null && jdbcMapping != null ) {
					return jdbcMapping;
				}
				else {
					final var parameterType =
							executionContext.getSession().getFactory().getMappingMetamodel()
									.resolveParameterBindType( bindValue );
					return parameterType instanceof JdbcMapping ? (JdbcMapping) parameterType : null;
				}
			}
		}
	}
	private void renderMilvusFromClause(FromClause fromClause) {
		if ( fromClause == null || fromClause.getRoots().isEmpty() ) {
			throw new UnsupportedOperationException( "Milvus doesn't support an empty from clause" );
		}
		if ( fromClause.getRoots().size() > 1 ) {
			throw new UnsupportedOperationException( "Milvus doesn't support multiple from clause items" );
		}
		final TableGroup root = fromClause.getRoots().get( 0 );
		if ( root.hasRealJoins() ) {
			throw new UnsupportedOperationException( "Milvus doesn't support joins" );
		}
		if ( !( root.getPrimaryTableReference() instanceof NamedTableReference tableReference ) ) {
			throw new UnsupportedOperationException( "Milvus only supports named table references" );
		}
		final AbstractMilvusQuery milvusQuery = (AbstractMilvusQuery) milvusStatement;
		milvusQuery.setCollectionName( tableReference.getTableId() );
		registerAffectedTable( tableReference );
	}


	@Override
	protected void renderDmlTargetTableExpression(NamedTableReference tableReference) {
		final AbstractMilvusCollectionStatement milvusQuery = (AbstractMilvusCollectionStatement) milvusStatement;
		milvusQuery.setCollectionName( tableReference.getTableId() );
		registerAffectedTable( tableReference );
	}

	@Override
	protected String determineColumnReferenceQualifier(ColumnReference columnReference) {
		// no aliases exist, so no qualifier
		return null;
	}





	@Override
	protected void renderNestedColumnReference(NestedColumnReference nestedColumnReference) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderAggregateColumnWriteExpression(AggregateColumnWriteExpression aggregateColumnWriteExpression) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderExtractUnit(ExtractUnit extractUnit) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderFormat(Format format) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderDistinct(Distinct distinct) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderOverflow(Overflow overflow) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderTrimSpecification(TrimSpecification trimSpecification) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderCastTarget(CastTarget castTarget) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderAnsiCaseSearchedExpression(CaseSearchedExpression caseSearchedExpression, Consumer<Expression> resultRenderer) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderAnsiCaseSimpleExpression(CaseSimpleExpression caseSimpleExpression, Consumer<Expression> resultRenderer) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderAny(Any any) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderEvery(Every every) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderSummarization(Summarization every) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderOver(Over<?> over) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderSqlSelectionExpression(SqlSelectionExpression expression) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderEntityTypeLiteral(EntityTypeLiteral expression) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderEmbeddableTypeLiteral(EmbeddableTypeLiteral expression) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderTuple(SqlTuple tuple) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderCollation(Collation collation) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderUnaryOperationExpression(UnaryOperation unaryOperationExpression) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderModifiedSubQueryExpression(ModifiedSubQueryExpression expression) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderBooleanExpressionPredicate(BooleanExpressionPredicate booleanExpressionPredicate) {
		// Milvus requires a comparison to use a boolean field as predicate
		appendSql( OPEN_PARENTHESIS );
		booleanExpressionPredicate.getExpression().accept( this );
		appendSql( booleanExpressionPredicate.isNegated() ? "==false" : "==true" );
		appendSql( CLOSE_PARENTHESIS );
	}

	@Override
	protected void renderFilterPredicate(FilterPredicate filterPredicate) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderFilterFragmentPredicate(FilterPredicate.FilterFragmentPredicate fragmentPredicate) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderSqlFragmentPredicate(SqlFragmentPredicate predicate) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderInSubQueryPredicate(InSubQueryPredicate inSubQueryPredicate) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderExistsPredicate(ExistsPredicate existsPredicate) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderThruthnessPredicate(ThruthnessPredicate predicate) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderDurationUnit(DurationUnit durationUnit) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderDuration(Duration duration) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderConversion(Conversion conversion) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderStandardTableInsert(TableInsertStandard tableInsert) {
		withClause( Clause.INSERT, () -> {
			MilvusInsert insert = new MilvusInsert();
			milvusStatement = insert;

			insert.setCollectionName( tableInsert.getMutatingTable().getTableName() );
			registerAffectedTable( tableInsert.getMutatingTable().getTableName() );

			withClause( Clause.VALUES, () -> {
				Map<String, MilvusTypedValue> values = new LinkedHashMap<>();
				tableInsert.forEachValueBinding( (columnPosition, columnValueBinding) -> {
					final ColumnWriteFragment valueExpression = columnValueBinding.getValueExpression();
					if ( valueExpression.getFragment().equals( "?" )) {
						if ( valueExpression.getParameters().size() != 1) {
							throw new UnsupportedOperationException( "Need a parameter expression for inserts");
						}
					}
					else {
						if ( valueExpression.getSqlTypedMapping() instanceof DiscriminatorMapping ) {
							if ( !valueExpression.getParameters().isEmpty() ) {
								throw new UnsupportedOperationException( "Need a constant for discriminator inserts" );
							}
						}
						else {
							throw new UnsupportedOperationException( "Need a simple parameter expression for inserts");
						}
					}
					values.put( columnValueBinding.getColumnReference().getColumnExpression(), renderValue( valueExpression ) );
				} );
				addDefaultEmbeddingDataIfNeeded( values, tableInsert );
				insert.getData().add( values );
			} );
		} );
		finishStatement();
	}

	private boolean hasVector(ModelPartContainer modelPartContainer) {
		if ( modelPartContainer instanceof EntityMappingType entityMappingType ) {
			final var attributeMappings = entityMappingType.getAttributeMappings();
			final var attributeCount = entityMappingType.getNumberOfAttributeMappings();
			for ( int i = 0; i < attributeCount; i++ ) {
				if ( hasVector( attributeMappings.get( i ) ) ) {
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

	static boolean isVector(int jdbcTypeCode) {
		return switch ( jdbcTypeCode ) {
			case SqlTypes.VECTOR, SqlTypes.VECTOR_BINARY, SqlTypes.VECTOR_INT8, SqlTypes.VECTOR_FLOAT16,
				SqlTypes.VECTOR_FLOAT32, SqlTypes.VECTOR_FLOAT64, SqlTypes.SPARSE_VECTOR_INT8,
				SqlTypes.SPARSE_VECTOR_FLOAT32, SqlTypes.SPARSE_VECTOR_FLOAT64 -> true;
			default -> false;
		};
	}

	@Override
	protected void renderCustomTableInsert(TableInsertCustomSql tableInsert) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderStandardTableDelete(TableDeleteStandard tableDelete) {
		MilvusDelete delete = new MilvusDelete();
		milvusStatement = delete;

		delete.setCollectionName( tableDelete.getMutatingTable().getTableName() );
		registerAffectedTable( tableDelete.getMutatingTable().getTableName() );

		withClause( Clause.WHERE, () -> {
			if ( tableDelete.getWhereFragment() == null && tableDelete.getNumberOfOptimisticLockBindings() == 0 ) {
				final ArrayList<MilvusTypedValue> values = new ArrayList<>( 1 );
				tableDelete.forEachKeyBinding( (columnPosition, columnValueBinding) -> {
					values.add( renderValue( columnValueBinding.getValueExpression() ) );
				} );
				delete.setIds( values );
			}
			else {
				// Non-key restrictions like e.g. a discriminator or version restriction require a filter
				tableDelete.forEachKeyBinding( (columnPosition, columnValueBinding) -> {
					if ( columnPosition > 0 ) {
						appendSql( " and " );
					}
					appendSql( columnValueBinding.getColumnReference().getColumnExpression() );
					appendSql( "==" );
					renderFilterValue( columnValueBinding.getValueExpression() );
				} );

				tableDelete.forEachOptimisticLockBinding( (columnPosition, columnValueBinding) -> {
					appendSql( " and " );
					appendSql( columnValueBinding.getColumnReference().getColumnExpression() );
					final ColumnWriteFragment valueExpression = columnValueBinding.getValueExpression();
					if ( valueExpression == null || valueExpression.getFragment() == null ) {
						appendSql( " is null" );
					}
					else {
						appendSql( "==" );
						renderFilterValue( valueExpression );
					}
				} );

				if ( tableDelete.getWhereFragment() != null ) {
					appendSql( " and (" );
					appendSql( tableDelete.getWhereFragment() );
					appendSql( ")" );
				}

				delete.setFilter( determineFilter() );
				getSqlBuffer().setLength( 0 );
			}
		} );
		finishStatement();
	}

	/**
	 * Renders a column write fragment into a filter expression,
	 * using filter template values for parameters.
	 */
	private void renderFilterValue(ColumnWriteFragment valueExpression) {
		if ( valueExpression.getParameters().isEmpty() ) {
			appendSql( valueExpression.getFragment() );
		}
		else {
			final MilvusParameterValue parameterValue = (MilvusParameterValue) renderValue( valueExpression );
			renderFilterTemplateParameter( parameterValue.position() );
		}
	}

	@Override
	protected void renderCustomTableDelete(TableDeleteCustomSql tableDelete) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderStandardTableUpdate(TableUpdateStandard tableUpdate) {
		if ( tableUpdate.getNumberOfOptimisticLockBindings() > 0 ) {
			throw new UnsupportedOperationException( "Optimistic locking not supported on Milvus" );
		}
		else if ( tableUpdate.getWhereFragment() != null ) {
			throw new UnsupportedOperationException( "Non-id predicates are not supported for updates on Milvus" );
		}
		else if ( tableUpdate.getNumberOfReturningColumns() > 0 ) {
			throw new UnsupportedOperationException( "Returning clause is not supported for updates on Milvus" );
		}

		withClause( Clause.UPDATE, () -> {
			MilvusUpsert update = new MilvusUpsert();
			milvusStatement = update;

			update.setCollectionName( tableUpdate.getMutatingTable().getTableName() );
			registerAffectedTable( tableUpdate.getMutatingTable().getTableName() );

			Map<String, MilvusTypedValue> data = new LinkedHashMap<>();
			update.setData( List.of( data ) );

			withClause( Clause.SET, () -> {
				tableUpdate.forEachValueBinding( (columnPosition, columnValueBinding) -> {
					data.put( columnValueBinding.getColumnReference().getColumnExpression(), renderValue( columnValueBinding.getValueExpression() ) );
				} );
				addDefaultEmbeddingDataIfNeeded( data, tableUpdate );
			} );

			withClause( Clause.WHERE, () -> {
				tableUpdate.forEachKeyBinding( (position, columnValueBinding) -> {
					data.put( columnValueBinding.getColumnReference().getColumnExpression(), renderValue( columnValueBinding.getValueExpression() ) );
				} );
			} );
		} );
		finishStatement();
	}

	@Override
	protected void renderOptionalTableUpdate(OptionalTableUpdate tableUpdate) {
		throw new UnsupportedOperationException();
	}

	@Override
	protected void renderCustomTableUpdate(TableUpdateCustomSql tableUpdate) {
		throw new UnsupportedOperationException();
	}
}
