/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.jdbc;

/**
 * The comparison operators of a {@link PineconeDistanceFilter}.
 */
public enum PineconeOperator {
	EQ( "$eq" ),
	NE( "$ne" ),
	GT( "$gt" ),
	GTE( "$gte" ),
	LT( "$lt" ),
	LTE( "$lte" );

	private final String symbol;

	PineconeOperator(String symbol) {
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
	public static PineconeOperator fromSymbol(String symbol) {
		for ( PineconeOperator operator : values() ) {
			if ( operator.symbol.equals( symbol ) ) {
				return operator;
			}
		}
		throw new IllegalArgumentException( "Unknown Pinecone comparison operator: " + symbol );
	}
}
