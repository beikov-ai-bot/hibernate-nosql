/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.qdrant.internal;

import org.hibernate.engine.config.spi.ConfigurationService;
import org.hibernate.engine.config.spi.StandardConverters;
import org.hibernate.qdrant.QdrantSettings;
import org.hibernate.service.spi.SessionFactoryServiceContributor;
import org.hibernate.service.spi.SessionFactoryServiceInitiator;
import org.hibernate.service.spi.SessionFactoryServiceInitiatorContext;
import org.hibernate.service.spi.SessionFactoryServiceRegistryBuilder;

/**
 * Contributes the {@link QdrantVectorColumns} service to every session factory.
 */
public class QdrantSessionFactoryServiceContributor implements SessionFactoryServiceContributor {

	@Override
	public void contribute(SessionFactoryServiceRegistryBuilder serviceRegistryBuilder) {
		serviceRegistryBuilder.addInitiator( new SessionFactoryServiceInitiator<QdrantVectorColumns>() {
			@Override
			public QdrantVectorColumns initiateService(SessionFactoryServiceInitiatorContext context) {
				return new QdrantVectorColumns(
						context.getServiceRegistry().requireService( ConfigurationService.class )
								.getSetting( QdrantSettings.RETAIN_ORIGINAL_VECTORS, StandardConverters.BOOLEAN, false )
				);
			}

			@Override
			public Class<QdrantVectorColumns> getServiceInitiated() {
				return QdrantVectorColumns.class;
			}
		} );
	}
}
