/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.chroma.internal;

import org.hibernate.service.spi.SessionFactoryServiceContributor;
import org.hibernate.service.spi.SessionFactoryServiceInitiator;
import org.hibernate.service.spi.SessionFactoryServiceInitiatorContext;
import org.hibernate.service.spi.SessionFactoryServiceRegistryBuilder;

/**
 * Contributes the {@link ChromaCollectionMetrics} service to every session factory.
 */
public class ChromaSessionFactoryServiceContributor implements SessionFactoryServiceContributor {

	@Override
	public void contribute(SessionFactoryServiceRegistryBuilder serviceRegistryBuilder) {
		serviceRegistryBuilder.addInitiator( new SessionFactoryServiceInitiator<ChromaCollectionMetrics>() {
			@Override
			public ChromaCollectionMetrics initiateService(SessionFactoryServiceInitiatorContext context) {
				return new ChromaCollectionMetrics();
			}

			@Override
			public Class<ChromaCollectionMetrics> getServiceInitiated() {
				return ChromaCollectionMetrics.class;
			}
		} );
	}
}
