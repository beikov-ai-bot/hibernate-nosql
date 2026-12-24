/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.jdbc;

/**
 * The comparison operators of a {@link WeaviateDistanceFilter}.
 */
public enum WeaviateOperator {
	EQ( "$eq" ),
	NE( "$ne" ),
	GT( "$gt" ),
	GTE( "$gte" ),
	LT( "$lt" ),
	LTE( "$lte" );

	private final String symbol;

	WeaviateOperator(String symbol) {
		this.symbol = symbol;
	}

	/**
	 * The name of the operator in the JSON form of a statement e.g. <code>$eq</code>.
	 */
	public String symbol() {
		return symbol;
	}

	/**
	 * @throws IllegalArgumentException If there is no operator with the given symbol
	 */
	public static WeaviateOperator fromSymbol(String symbol) {
		for ( WeaviateOperator operator : values() ) {
			if ( operator.symbol.equals( symbol ) ) {
				return operator;
			}
		}
		throw new IllegalArgumentException( "Unknown Weaviate comparison operator: " + symbol );
	}
}
