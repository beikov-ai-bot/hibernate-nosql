/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.internal;

import org.hibernate.engine.query.spi.NativeQueryInterpreter;
import org.hibernate.chroma.jdbc.ChromaJsonHelper;
import org.hibernate.chroma.jdbc.ChromaStatementDefinition;
import org.hibernate.query.sql.spi.ParameterRecognizer;


public class ChromaNativeQueryInterpreter implements NativeQueryInterpreter {
	@Override
	public void recognizeParameters(String nativeQuery, ParameterRecognizer recognizer) {
		final ChromaStatementDefinition chromaStatementDefinition = ChromaJsonHelper.parseDefinition( nativeQuery );
		final int parameterCount = chromaStatementDefinition.parameterCount();
		nativeQuery.chars().forEach( c -> recognizer.other( (char) c ) );
		for ( int i = 0; i < parameterCount; i++ ) {
			recognizer.ordinalParameter( -1 );
		}
	}
}
