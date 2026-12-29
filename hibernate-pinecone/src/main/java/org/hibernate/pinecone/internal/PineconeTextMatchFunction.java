/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.internal;

import org.hibernate.metamodel.model.domain.ReturnableType;
import org.hibernate.query.sqm.function.AbstractSqmSelfRenderingFunctionDescriptor;
import org.hibernate.query.sqm.produce.function.ArgumentTypesValidator;
import org.hibernate.query.sqm.produce.function.StandardArgumentsValidators;
import org.hibernate.query.sqm.produce.function.StandardFunctionArgumentTypeResolvers;
import org.hibernate.query.sqm.produce.function.StandardFunctionReturnTypeResolvers;
import org.hibernate.sql.ast.spi.SqlAstNode;
import org.hibernate.sql.ast.spi.query.expression.Expression;
import org.hibernate.sql.ast.spi.translation.SqlAstTranslator;
import org.hibernate.sql.spi.SqlAppender;
import org.hibernate.type.StandardBasicTypes;
import org.hibernate.type.spi.TypeConfiguration;

import java.util.List;

import static org.hibernate.query.sqm.produce.function.FunctionParameterType.STRING;
import static org.hibernate.query.sqm.produce.function.FunctionParameterType.STRING_OR_CLOB;

/**
 * A predicate that renders a filter with one of the text-match operators of Pinecone on a long text column,
 * which only the Documents API supports. The text is split into tokens with the analyzer of the field.
 */
public class PineconeTextMatchFunction extends AbstractSqmSelfRenderingFunctionDescriptor {

	/**
	 * The documents that contain the tokens of the text next to each other and in the same order.
	 */
	public static final String MATCH_PHRASE = "match_phrase";
	/**
	 * The documents that contain all tokens of the text.
	 */
	public static final String MATCH_ALL = "match_all";
	/**
	 * The documents that contain at least one token of the text.
	 */
	public static final String MATCH_ANY = "match_any";

	private final String operator;

	public PineconeTextMatchFunction(String name, TypeConfiguration typeConfiguration) {
		super(
				name,
				new ArgumentTypesValidator( StandardArgumentsValidators.exactly( 2 ), STRING_OR_CLOB, STRING ),
				StandardFunctionReturnTypeResolvers.invariant(
						typeConfiguration.getBasicTypeRegistry().resolve( StandardBasicTypes.BOOLEAN )
				),
				StandardFunctionArgumentTypeResolvers.invariant( typeConfiguration, STRING_OR_CLOB, STRING )
		);
		this.operator = "$" + name;
	}

	@Override
	public boolean isPredicate() {
		return true;
	}

	@Override
	public String getSignature(String name) {
		return "(STRING text, STRING query)";
	}

	@Override
	public void render(
			SqlAppender sqlAppender,
			List<? extends SqlAstNode> arguments,
			ReturnableType<?> returnType,
			SqlAstTranslator<?> walker) {
		( (PineconeSqlAstTranslator<?>) walker ).renderTextMatchPredicate(
				operator,
				(Expression) arguments.get( 0 ),
				(Expression) arguments.get( 1 )
		);
	}
}
