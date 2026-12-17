package com.example.bpp.masterdata.internal.domain;

import com.example.bpp.masterdata.PortView;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import org.hibernate.annotations.Immutable;

/** Table {@code port}. Read only for now; how ports are created is decided in milestone M3. */
@Entity
@Immutable
@Table(name = "port")
public class Port {

    @Id
    private Long id;

    @Column(name = "unlocode", nullable = false, length = 5)
    private String unlocode;

    @Column(name = "name", nullable = false, length = 100)
    private String name;

    protected Port() {}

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
