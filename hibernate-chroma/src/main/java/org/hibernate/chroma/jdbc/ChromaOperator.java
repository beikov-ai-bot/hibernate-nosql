/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.jdbc;

/**
 * The comparison operators of a {@link ChromaDistanceFilter}.
 */
public enum ChromaOperator {
	EQ( "$eq" ),
	NE( "$ne" ),
	GT( "$gt" ),
	GTE( "$gte" ),
	LT( "$lt" ),
	LTE( "$lte" );

	private final String symbol;

	ChromaOperator(String symbol) {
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
	public static ChromaOperator fromSymbol(String symbol) {
		for ( ChromaOperator operator : values() ) {
			if ( operator.symbol.equals( symbol ) ) {
				return operator;
			}
		}
		throw new IllegalArgumentException( "Unknown Chroma comparison operator: " + symbol );
	}
}
