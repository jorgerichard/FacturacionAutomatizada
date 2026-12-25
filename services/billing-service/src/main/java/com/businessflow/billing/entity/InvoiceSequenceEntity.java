package com.businessflow.billing.entity;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "billing_invoice_sequence")
public class InvoiceSequenceEntity {

    @Id
    private String name;

    private Long nextValue;

    protected InvoiceSequenceEntity() {
    }

    public InvoiceSequenceEntity(String name, Long nextValue) {
        this.name = name;
        this.nextValue = nextValue;
    }

    public Long getNextValue() {
        return nextValue;
    }

    public void setNextValue(Long nextValue) {
        this.nextValue = nextValue;
    }
}
