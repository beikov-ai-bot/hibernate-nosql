/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.internal;

import org.hibernate.engine.query.spi.NativeQueryInterpreter;
import org.hibernate.pinecone.jdbc.PineconeJsonHelper;
import org.hibernate.pinecone.jdbc.PineconeStatementDefinition;
import org.hibernate.query.sql.spi.ParameterRecognizer;


public class PineconeNativeQueryInterpreter implements NativeQueryInterpreter {
	@Override
	public void recognizeParameters(String nativeQuery, ParameterRecognizer recognizer) {
		final PineconeStatementDefinition pineconeStatementDefinition = PineconeJsonHelper.parseDefinition( nativeQuery );
		final int parameterCount = pineconeStatementDefinition.parameterCount();
		nativeQuery.chars().forEach( c -> recognizer.other( (char) c ) );
		for ( int i = 0; i < parameterCount; i++ ) {
			recognizer.ordinalParameter( -1 );
		}
	}
}
