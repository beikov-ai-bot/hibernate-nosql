/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.mapping.primarykey.generated;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.basic.test.mapping.primarykey.AbstractPrimaryKeyEntity;

import java.util.UUID;

@Entity
@Table(name = "uuididprimarykeyentity")
public class UuidIdPrimaryKeyEntity extends AbstractPrimaryKeyEntity<UUID> {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	public UuidIdPrimaryKeyEntity() {
	}

	public UuidIdPrimaryKeyEntity(String name) {
		super( name );
	}

	@Override
	public UUID getId() {
		return id;
	}

	@Override
	public void setId(UUID id) {
		this.id = id;
	}
}
