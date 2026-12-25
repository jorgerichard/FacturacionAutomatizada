package com.businessflow.customer.service;

import com.businessflow.customer.dto.CustomerRequest;
import com.businessflow.customer.dto.CustomerResponse;
import com.businessflow.customer.entity.CustomerEntity;
import com.businessflow.customer.repository.CustomerRepository;
import org.springframework.stereotype.Service;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.transaction.annotation.Transactional;
import java.util.Locale;

import java.util.List;

@Service
public class CustomerService {

    private final CustomerRepository repository;

    public CustomerService(CustomerRepository repository) {
        this.repository = repository;
    }

    public long countCustomers() {
        return repository.count();
    }

    public List<CustomerResponse> list() {
        return repository.findAll().stream().map(this::toResponse).toList();
    }

    public CustomerResponse get(Long id) {
        return toResponse(find(id));
    }

    @Transactional
    public CustomerResponse create(CustomerRequest request) {
        String rut = validate(request);
        rejectDuplicate(rut, null);
        return persist(new CustomerEntity(request.name().trim(), rut, request.email().trim()));
    }

    @Transactional
    public CustomerResponse update(Long id, CustomerRequest request) {
        String rut = validate(request);
        CustomerEntity entity = lock(id);
        String existingRut;
        try {
            existingRut = canonicalRut(entity.getRut());
        } catch (IllegalArgumentException invalidHistoricalRut) {
            throw new CustomerConflictException("El RUT histórico requiere conciliación antes de editar el cliente.");
        }
        if (!existingRut.equals(rut)) {
            throw new CustomerConflictException("No se puede cambiar el RUT de un cliente registrado. Registra otra identidad o solicita conciliación.");
        }
        rejectDuplicate(rut, id);
        entity.setName(request.name().trim());
        entity.setRut(rut);
        entity.setEmail(request.email().trim());
        return persist(entity);
    }

    private void rejectDuplicate(String rut, Long id) {
        if (repository.countOtherCanonicalRut(rut.replace("-", ""), id == null ? -1L : id) > 0) {
            throw new CustomerConflictException();
        }
    }

    private CustomerResponse persist(CustomerEntity entity) {
        try {
            return toResponse(repository.saveAndFlush(entity));
        } catch (DataIntegrityViolationException ex) {
            // Canonical new writes share the existing unique database constraint.
            throw new CustomerConflictException();
        }
    }

    @Transactional
    public void delete(Long id) {
        // Preserve every cross-service reference; DELETE is a reversible archive, never a physical removal.
        setActiveInternal(id, false);
    }

    @Transactional
    public CustomerResponse setActive(Long id, boolean active) {
        return setActiveInternal(id, active);
    }

    private CustomerResponse setActiveInternal(Long id, boolean active) {
        var entity = lock(id);
        if (entity.isActive() == active) return toResponse(entity);
        entity.setActive(active);
        return toResponse(repository.saveAndFlush(entity));
    }

    private CustomerEntity lock(Long id) {
        return repository.lockById(id).orElseThrow(() -> new CustomerNotFoundException(id));
    }

    private CustomerEntity find(Long id) {
        return repository.findById(id)
                .orElseThrow(() -> new CustomerNotFoundException(id));
    }

    private String validate(CustomerRequest request) {
        if (request == null || request.name() == null || request.name().isBlank()
                || request.name().trim().length() > 255) {
            throw new IllegalArgumentException("El nombre del cliente es obligatorio (máximo 255 caracteres)");
        }
        if (request.email() == null || request.email().trim().length() > 255
                || !request.email().trim().matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) {
            throw new IllegalArgumentException("El email del cliente no es válido");
        }
        return canonicalRut(request.rut());
    }

    private String canonicalRut(String value) {
        if (value == null || value.length() > 32
                || !value.trim().matches("(?:[0-9]{1,8}|[0-9]{1,2}(?:\\.[0-9]{3}){1,2})-?[0-9Kk]")) {
            throw new IllegalArgumentException("Ingresa un RUT válido");
        }
        String compact = value.trim().replace(".", "").replace("-", "").toUpperCase(Locale.ROOT);
        String digits = compact.substring(0, compact.length() - 1);
        if (digits.length() > 8 || digits.charAt(0) == '0') {
            throw new IllegalArgumentException("Ingresa un RUT válido");
        }
        int sum = 0, factor = 2;
        for (int i = digits.length() - 1; i >= 0; i--) {
            sum += (digits.charAt(i) - '0') * factor;
            factor = factor == 7 ? 2 : factor + 1;
        }
        int check = 11 - sum % 11;
        char expected = check == 11 ? '0' : check == 10 ? 'K' : (char) ('0' + check);
        if (compact.charAt(compact.length() - 1) != expected) {
            throw new IllegalArgumentException("El dígito verificador del RUT no es válido");
        }
        return digits + "-" + expected;
    }

    private CustomerResponse toResponse(CustomerEntity entity) {
        return new CustomerResponse(entity.getId(), entity.getName(), entity.getRut(), entity.getEmail(), entity.isActive());
    }
}
