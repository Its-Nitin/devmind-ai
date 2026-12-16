package com.acme.service;

import com.acme.model.Owner;
import com.acme.model.Pet;
import com.acme.repo.OwnerRepository;
import com.acme.util.Names;
import java.util.List;
import org.external.Client;

public class OwnerServiceImpl implements OwnerService {

    private final OwnerRepository repository;

    private final Client client;

    public OwnerServiceImpl(OwnerRepository repository, Client client) {
        this.repository = repository;
        this.client = client;
    }

    @Override
    public Owner find(int id) {
        return repository.findById(id);
    }

    public void rename(int id, String name) {
        Owner owner = find(id);
        owner.setName(Names.normalize(name));
        repository.save(owner);
    }

    public Owner create() {
        return new Owner();
    }

    public String describe(Owner owner) {
        return format(owner) + format(owner.getName());
    }

    String format(Owner owner) {
        return owner.getName();
    }

    String format(String text) {
        return text.trim();
    }

    public List<String> names(List<Owner> owners) {
        return owners.stream().map(Owner::getName).toList();
    }

    public String petName(Pet pet) {
        return pet.name();
    }

    public void sync(Owner owner) {
        client.fetch().audit(owner);
        client.store().save(owner);
    }

    public void archive(Owner owner) {
        lookup().save(owner);
    }

    private Client lookup() {
        return client;
    }
}
