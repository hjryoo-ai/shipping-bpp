package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.PortView;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.util.Objects;
import org.hibernate.annotations.Immutable;

/** Table {@code port}. Created, never changed: the API has no way to update or delete a port. */
@Entity
@Immutable
@Table(name = "port")
public class Port {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "unlocode", nullable = false, length = 5)
    private String unlocode;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    protected Port() {}

    Port(String unlocode, String name) {
        this.unlocode = Objects.requireNonNull(unlocode, "unlocode");
        this.name = Objects.requireNonNull(name, "name");
    }

    PortView toView() {
        return new PortView(id, unlocode, name);
    }

    @Override
    public boolean equals(Object other) {
        return this == other || (other instanceof Port port && id != null && id.equals(port.id));
    }

    @Override
    public int hashCode() {
        return Port.class.hashCode();
    }
}
