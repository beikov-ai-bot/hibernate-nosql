/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.weaviate.internal;

import org.hibernate.service.spi.SessionFactoryServiceContributor;
import org.hibernate.service.spi.SessionFactoryServiceInitiator;
import org.hibernate.service.spi.SessionFactoryServiceInitiatorContext;
import org.hibernate.service.spi.SessionFactoryServiceRegistryBuilder;

/**
 * Contributes the {@link WeaviateVectorColumns} service to every session factory.
 */
public class WeaviateSessionFactoryServiceContributor implements SessionFactoryServiceContributor {

	@Override
	public void contribute(SessionFactoryServiceRegistryBuilder serviceRegistryBuilder) {
		serviceRegistryBuilder.addInitiator( new SessionFactoryServiceInitiator<WeaviateVectorColumns>() {
			@Override
			public WeaviateVectorColumns initiateService(SessionFactoryServiceInitiatorContext context) {
				return new WeaviateVectorColumns();
			}

			@Override
			public Class<WeaviateVectorColumns> getServiceInitiated() {
				return WeaviateVectorColumns.class;
			}
		} );
	}
}
