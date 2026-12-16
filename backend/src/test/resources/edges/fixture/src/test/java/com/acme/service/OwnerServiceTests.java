package com.acme.service;

import static org.external.Assertions.assertThat;
import static org.external.Matchers.*;

import com.acme.model.Owner;
import org.external.Widget;

class OwnerServiceTests {

    private OwnerService service;

    void findsOwner() {
        Owner owner = service.find(1);
    }

    void usesLibraries() {
        assertThat(service);
        status();
        Object widget = new Widget();
        assertThat(service).isNotNull();
        new Widget().render();
    }
}
