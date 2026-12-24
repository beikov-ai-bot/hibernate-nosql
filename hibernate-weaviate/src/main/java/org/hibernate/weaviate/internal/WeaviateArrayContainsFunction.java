/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.internal;

import org.hibernate.dialect.function.array.ArrayContainsUnnestFunction;
import org.hibernate.metamodel.mapping.JdbcMapping;
import org.hibernate.metamodel.mapping.JdbcMappingContainer;
import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.BasicPluralType;
import org.hibernate.type.spi.TypeConfiguration;

import java.util.List;

/**
 * Renders a filter that uses the Weaviate <code>$contains</code> operator on an array column.
 */
public class WeaviateArrayContainsFunction extends ArrayContainsUnnestFunction {

	public WeaviateArrayContainsFunction(TypeConfiguration typeConfiguration) {
		super( true, typeConfiguration );
	}

	@Override
	public void render(
			SqlAppender sqlAppender,
			List<? extends SqlAstNode> sqlAstArguments,
			ReturnableType<?> returnType,
			SqlAstTranslator<?> walker) {
		final Expression haystackExpression = (Expression) sqlAstArguments.get( 0 );
		final Expression needleExpression = (Expression) sqlAstArguments.get( 1 );
		final JdbcMappingContainer needleTypeContainer = needleExpression.getExpressionType();
		final JdbcMapping needleType = needleTypeContainer == null ? null : needleTypeContainer.getSingleJdbcMapping();
		( (WeaviateSqlAstTranslator<?>) walker ).renderArrayPredicate(
				// The deprecated form of array_contains accepts an array as needle and behaves like array_includes
				needleType == null || needleType instanceof BasicPluralType<?, ?>
						? WeaviateSqlAstTranslator.ArrayPredicateKind.INCLUDES
						: WeaviateSqlAstTranslator.ArrayPredicateKind.CONTAINS,
				haystackExpression,
				needleExpression
		);
	}
}
