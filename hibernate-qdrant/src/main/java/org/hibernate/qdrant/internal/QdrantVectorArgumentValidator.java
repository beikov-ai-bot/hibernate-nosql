/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.internal;

import org.hibernate.qdrant.QdrantTypes;
import org.hibernate.query.sqm.produce.function.ArgumentsValidator;
import org.hibernate.query.sqm.produce.function.FunctionArgumentException;
import org.hibernate.query.sqm.spi.SqmExpressible;
import org.hibernate.query.sqm.tree.spi.SqmTypedNode;
import org.hibernate.query.sqm.tree.spi.domain.SqmDomainType;
import org.hibernate.type.BasicType;
import org.hibernate.type.BindingContext;

import java.util.List;

/**
 * Validates that the arguments of a vector function are vectors, which includes the vector types
 * that are specific to Qdrant, see {@link QdrantTypes}.
 */
public class QdrantVectorArgumentValidator implements ArgumentsValidator {

	public static final ArgumentsValidator INSTANCE = new QdrantVectorArgumentValidator();

	@Override
	public void validate(List<? extends SqmTypedNode<?>> arguments, String functionName, BindingContext bindingContext) {
		for ( int i = 0; i < arguments.size(); i++ ) {
			final SqmExpressible<?> expressible = arguments.get( i ).getExpressible();
			final SqmDomainType<?> type = expressible == null ? null : expressible.getSqmType();
			if ( type != null && !isVectorType( type ) ) {
				throw new FunctionArgumentException(
						String.format(
								"Parameter %d of function '%s()' requires a vector type, but argument is of type '%s'",
								i,
								functionName,
								type.getTypeName()
						)
				);
			}
		}
	}

	private static boolean isVectorType(SqmExpressible<?> type) {
		return type instanceof BasicType<?> basicType
				&& QdrantSqlAstTranslator.isVector( basicType.getJdbcType().getDefaultSqlTypeCode() );
	}
}
