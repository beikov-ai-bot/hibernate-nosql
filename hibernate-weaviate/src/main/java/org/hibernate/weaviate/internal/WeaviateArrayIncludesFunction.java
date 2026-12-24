/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.internal;

import org.hibernate.dialect.function.array.ArrayIncludesUnnestFunction;
import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.spi.TypeConfiguration;

import java.util.List;

/**
 * Renders a filter that matches when the array column contains all the elements of the argument.
 */
public class WeaviateArrayIncludesFunction extends ArrayIncludesUnnestFunction {

	public WeaviateArrayIncludesFunction(TypeConfiguration typeConfiguration) {
		super( true, typeConfiguration );
	}

	@Override
	public void render(
			SqlAppender sqlAppender,
			List<? extends SqlAstNode> sqlAstArguments,
			ReturnableType<?> returnType,
			SqlAstTranslator<?> walker) {
		( (WeaviateSqlAstTranslator<?>) walker ).renderArrayPredicate(
				WeaviateSqlAstTranslator.ArrayPredicateKind.INCLUDES,
				(Expression) sqlAstArguments.get( 0 ),
				(Expression) sqlAstArguments.get( 1 )
		);
	}
}
