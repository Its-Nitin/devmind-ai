package com.acme.web;

import com.acme.model.Owner;
import com.acme.service.OwnerService;
import org.external.GeneratedApi;
import org.external.Mapper;

public class OwnerController implements GeneratedApi {

    private final OwnerService service;

    private final Mapper mapper;

    public OwnerController(OwnerService service, Mapper mapper) {
        this.service = service;
        this.mapper = mapper;
    }

    public Owner show(int id) {
        return service.find(id);
    }

    public Owner showThis(int id) {
        return this.service.find(id);
    }

    public Object render(Owner owner) {
        return mapper.toDto(owner);
    }
}
