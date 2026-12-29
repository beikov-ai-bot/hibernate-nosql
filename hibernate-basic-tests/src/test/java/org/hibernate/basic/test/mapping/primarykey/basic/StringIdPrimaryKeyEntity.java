/*
 * SPDX-License-Identifier: Apache-2.0
 * Copyright Red Hat Inc. and Hibernate Authors
 */
package org.hibernate.basic.test.mapping.primarykey.basic;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.basic.test.mapping.primarykey.AbstractPrimaryKeyEntity;

@Entity
@Table(name = "stringidprimarykeyentity")
public class StringIdPrimaryKeyEntity extends AbstractPrimaryKeyEntity<String> {

	@Id
	private String id;

	public StringIdPrimaryKeyEntity() {
	}

	public StringIdPrimaryKeyEntity(String id, String name) {
		super( name );
		this.id = id;
	}

	@Override
	public String getId() {
		return id;
	}

	@Override
	public void setId(String id) {
		this.id = id;
	}
}
