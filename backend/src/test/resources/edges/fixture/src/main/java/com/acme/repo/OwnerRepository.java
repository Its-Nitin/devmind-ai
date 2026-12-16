package com.acme.repo;

import com.acme.model.Owner;

public interface OwnerRepository {

    Owner findById(int id);

    void save(Owner owner);
}
