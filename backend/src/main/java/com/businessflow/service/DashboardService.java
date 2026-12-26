package com.businessflow.service;

import com.businessflow.dto.DashboardSummaryResponse;
import com.businessflow.repository.ProductRepository;
import org.springframework.stereotype.Service;

@Service
public class DashboardService {
    private final ProductRepository productRepository;

    public DashboardService(ProductRepository productRepository) {
        this.productRepository = productRepository;
    }

    public DashboardSummaryResponse getSummary() {
        // Only this backend's catalog is authoritative here. The BFF adds Customer/Billing counts.
        // A monthly sales calculation needs an agreed rule and a matching authoritative timestamp.
        return new DashboardSummaryResponse(null, productRepository.count(), null, null);
    }
}
