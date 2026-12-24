/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.internal;

import org.hibernate.engine.query.spi.NativeQueryInterpreter;
import org.hibernate.weaviate.jdbc.WeaviateJsonHelper;
import org.hibernate.weaviate.jdbc.WeaviateStatementDefinition;
import org.hibernate.query.sql.spi.ParameterRecognizer;


public class WeaviateNativeQueryInterpreter implements NativeQueryInterpreter {
	@Override
	public void recognizeParameters(String nativeQuery, ParameterRecognizer recognizer) {
		final WeaviateStatementDefinition weaviateStatementDefinition = WeaviateJsonHelper.parseDefinition( nativeQuery );
		final int parameterCount = weaviateStatementDefinition.parameterCount();
		nativeQuery.chars().forEach( c -> recognizer.other( (char) c ) );
		for ( int i = 0; i < parameterCount; i++ ) {
			recognizer.ordinalParameter( -1 );
		}
	}
}
