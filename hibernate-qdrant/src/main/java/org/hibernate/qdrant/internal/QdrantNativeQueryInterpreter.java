/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.internal;

import org.hibernate.engine.query.spi.NativeQueryInterpreter;
import org.hibernate.qdrant.jdbc.QdrantJsonHelper;
import org.hibernate.qdrant.jdbc.QdrantStatementDefinition;
import org.hibernate.query.sql.spi.ParameterRecognizer;


public class QdrantNativeQueryInterpreter implements NativeQueryInterpreter {
	@Override
	public void recognizeParameters(String nativeQuery, ParameterRecognizer recognizer) {
		final QdrantStatementDefinition qdrantStatementDefinition = QdrantJsonHelper.parseDefinition( nativeQuery );
		final int parameterCount = qdrantStatementDefinition.parameterCount();
		nativeQuery.chars().forEach( c -> recognizer.other( (char) c ) );
		for ( int i = 0; i < parameterCount; i++ ) {
			recognizer.ordinalParameter( -1 );
		}
	}
}
