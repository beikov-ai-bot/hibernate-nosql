/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.pinecone.internal;

import org.hibernate.service.spi.SessionFactoryServiceContributor;
import org.hibernate.service.spi.SessionFactoryServiceInitiator;
import org.hibernate.service.spi.SessionFactoryServiceInitiatorContext;
import org.hibernate.service.spi.SessionFactoryServiceRegistryBuilder;

/**
 * Contributes the {@link PineconeIndexMetrics} service to every session factory.
 */
public class PineconeSessionFactoryServiceContributor implements SessionFactoryServiceContributor {

	@Override
	public void contribute(SessionFactoryServiceRegistryBuilder serviceRegistryBuilder) {
		serviceRegistryBuilder.addInitiator( new SessionFactoryServiceInitiator<PineconeIndexMetrics>() {
			@Override
			public PineconeIndexMetrics initiateService(SessionFactoryServiceInitiatorContext context) {
				return new PineconeIndexMetrics();
			}

			@Override
			public Class<PineconeIndexMetrics> getServiceInitiated() {
				return PineconeIndexMetrics.class;
			}
		} );
	}
}
