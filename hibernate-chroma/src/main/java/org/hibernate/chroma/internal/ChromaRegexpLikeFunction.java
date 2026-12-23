/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.internal;

import org.hibernate.dialect.function.RegexpLikePredicateFunction;
import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.spi.TypeConfiguration;

import java.util.List;

/**
 * Renders a filter that uses the Chroma <code>$regex</code> operator on the document.
 */
public class ChromaRegexpLikeFunction extends RegexpLikePredicateFunction {

	public ChromaRegexpLikeFunction(TypeConfiguration typeConfiguration) {
		super( typeConfiguration );
	}

	@Override
	public void render(
			SqlAppender sqlAppender,
			List<? extends SqlAstNode> arguments,
			ReturnableType<?> returnType,
			SqlAstTranslator<?> walker) {
		if ( arguments.size() > 2 ) {
			throw new UnsupportedOperationException( "Chroma does not support flags for regexp_like" );
		}
		( (ChromaSqlAstTranslator<?>) walker ).renderRegexPredicate(
				(Expression) arguments.get( 0 ),
				(Expression) arguments.get( 1 )
		);
	}
}
