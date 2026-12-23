/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.internal;

import org.hibernate.boot.Metadata;
import org.hibernate.boot.model.relational.SqlStringGenerationContext;
import org.hibernate.mapping.Index;
import org.hibernate.tool.schema.spi.Exporter;

public class ChromaIndexExporter implements Exporter<Index> {

	public static final ChromaIndexExporter INSTANCE = new ChromaIndexExporter();

	@Override
	public String[] getSqlCreateStrings(Index exportable, Metadata metadata, SqlStringGenerationContext context) {
		// Handled via ChromaTableExporter
		return NO_COMMANDS;
	}

	@Override
	public String[] getSqlDropStrings(Index exportable, Metadata metadata, SqlStringGenerationContext context) {
		// Handled via ChromaTableExporter
		return NO_COMMANDS;
	}
}
