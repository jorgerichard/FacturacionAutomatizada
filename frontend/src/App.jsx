import { useEffect, useRef, useState } from 'react';
import { buildApiUrl } from './api';
import { downloadBusinessPdf } from './documentDownload';
import DocumentMailButton from './DocumentMailButton';
import InvoiceCommercialReport from './InvoiceCommercialReport';
import { formatClp, formatDecimal } from './exactMoney.mjs';

const initialOrder = { customerName: '', customerId: '', productId: '', quantity: '1', status: 'Borrador' };

function chileToday() {
  const parts = new Intl.DateTimeFormat('en-CA', { timeZone: 'America/Santiago',
    year: 'numeric', month: '2-digit', day: '2-digit' }).formatToParts(new Date());
  const fields = Object.fromEntries(parts.map(part => [part.type, part.value]));
  return fields.year + '-' + fields.month + '-' + fields.day;
}

function initialReportFilter() {
  const today = chileToday();
  return { from: today.slice(0, 7) + '-01', to: today, customerId: '0', status: 'Todos' };
}

const navItems = [
  { key: 'overview', label: 'Resumen', icon: '📊' },
  { key: 'customers', label: 'Clientes', icon: '👥' },
  { key: 'products', label: 'Productos', icon: '🛒' },
  { key: 'inventory', label: 'Inventario', icon: '📦' },
  { key: 'quotations', label: 'Cotizaciones', icon: '📝' },
  { key: 'sales', label: 'Ventas', icon: '💰' },
  { key: 'invoices', label: 'Facturas', icon: '🧾' },
  { key: 'collections', label: 'Cobranzas', icon: '💳' },
  { key: 'reports', label: 'Reportes', icon: '📈' },
  { key: 'receipts', label: 'Boletas', icon: '📄' },
];

function App() {
  const [message, setMessage] = useState('Cargando...');
  const [customers, setCustomers] = useState([]);
  const [products, setProducts] = useState([]);
  const [quotations, setQuotations] = useState([]);
  const [invoices, setInvoices] = useState([]);
  const [inventory, setInventory] = useState([]);
  const [dashboard, setDashboard] = useState(null);
  const [reportFilter, setReportFilter] = useState(initialReportFilter);
  const [salesReport, setSalesReport] = useState(null);
  const [loadingSalesReport, setLoadingSalesReport] = useState(false);
  const reportRequest = useRef(0);
  const [token, setToken] = useState(localStorage.getItem('bf-token') || '');
  const [isAuthenticated, setIsAuthenticated] = useState(!!localStorage.getItem('bf-token'));
  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [activeView, setActiveView] = useState('overview');
  const [userName, setUserName] = useState('Operador');
  const [userRoles, setUserRoles] = useState([]);
  const [authError, setAuthError] = useState('');
  const [statusError, setStatusError] = useState('');
  const [downloadingPdf, setDownloadingPdf] = useState('');
  const [documentMailAvailable, setDocumentMailAvailable] = useState(false);
  const [customerForm, setCustomerForm] = useState({ name: '', rut: '', email: '' });
  const [quotationForm, setQuotationForm] = useState({ customerName: '', customerId: '', productId: '', quantity: '1' });
  const [savingQuotation, setSavingQuotation] = useState(false);
  const [convertingQuotation, setConvertingQuotation] = useState(null);
  const quotationRequestInFlight = useRef(false);
  const quotationsRevision = useRef(0);
  const [feedback, setFeedback] = useState('');
  const [invoiceForm, setInvoiceForm] = useState({ customerId: '', total: '0' });
  const [showInvoiceForm, setShowInvoiceForm] = useState(false);
  const [orderForm, setOrderForm] = useState(initialOrder);
  const [showOrderForm, setShowOrderForm] = useState(false);
  const [savingOrder, setSavingOrder] = useState(false);
  const [receiptForm, setReceiptForm] = useState({ invoiceId: '' });
  const [receipts, setReceipts] = useState([]);
  const [orders, setOrders] = useState([]);
  const ordersRevision = useRef(0);
  const orderConfirmationInFlight = useRef(false);
  const [confirmingOrder, setConfirmingOrder] = useState(null);
  const [cancellingSaleId, setCancellingSaleId] = useState(null);
  const [saleCancelReason, setSaleCancelReason] = useState('');
  const [savingCancellation, setSavingCancellation] = useState(false);
  const cancellationInFlight = useRef(false);
  const [saleCancellation, setSaleCancellation] = useState(null);
  const [invoiceSaleId, setInvoiceSaleId] = useState(null);
  const [saleInvoiceCustomerId, setSaleInvoiceCustomerId] = useState('');
  const [issuingSaleInvoice, setIssuingSaleInvoice] = useState(false);
  const saleInvoiceInFlight = useRef(false);
  const invoiceRevision = useRef(0);
  const [customerSearch, setCustomerSearch] = useState('');
  const [productSearch, setProductSearch] = useState('');
  const [productCategoryFilter, setProductCategoryFilter] = useState('Todos');
  const [inventorySearch, setInventorySearch] = useState('');
  const [receiptSearch, setReceiptSearch] = useState('');
  const [inventoryMovement, setInventoryMovement] = useState({ sku: '', type: 'IN', quantity: '' });
  const [savingInventoryMovement, setSavingInventoryMovement] = useState(false);
  const movementInFlight = useRef(false);
  const inventoryRevision = useRef(0);
  const [salesSearch, setSalesSearch] = useState('');
  const [salesStatusFilter, setSalesStatusFilter] = useState('Todos');
  const [invoiceSearch, setInvoiceSearch] = useState('');
  const [invoiceStatusFilter, setInvoiceStatusFilter] = useState('Todos');
  const [collectionSearch, setCollectionSearch] = useState('');
  const [collectionStatusFilter, setCollectionStatusFilter] = useState('Todos');
  const [paymentStatusMap, setPaymentStatusMap] = useState({});
  const [editingCustomerId, setEditingCustomerId] = useState(null);
  const [customerEditForm, setCustomerEditForm] = useState({ name: '', rut: '', email: '' });
  const [editingProductId, setEditingProductId] = useState(null);
  const [productEditForm, setProductEditForm] = useState({ name: '', sku: '', price: '' });
  const [editingInvoiceId, setEditingInvoiceId] = useState(null);
  const [invoiceEditForm, setInvoiceEditForm] = useState({ customerName: '', total: '' });

  const isAdmin = userRoles.includes('ADMIN');

  useEffect(() => {
    setDocumentMailAvailable(false);
    if (!token || !isAdmin) return;
    const controller = new AbortController();
    fetch(buildApiUrl('/api/document-emails/availability'), {
      headers: { Authorization: `Bearer ${token}` },
      signal: controller.signal,
    }).then((response) => response.ok ? response.json() : null)
      .then((data) => { if (!controller.signal.aborted) setDocumentMailAvailable(data?.enabled === true); })
      .catch(() => {});
    return () => controller.abort();
  }, [token, isAdmin]);

  const recentCustomers = customers.slice(0, 3);
  const recentProducts = products.slice(0, 3);
  const recentInvoices = invoices.slice(0, 3);

  const filteredCustomers = customers.filter((customer) => {
    const query = customerSearch.toLowerCase().trim();
    if (!query) return true;
    return customer.name.toLowerCase().includes(query) || customer.rut?.toLowerCase().includes(query);
  });

  const productCategories = Array.from(new Set(products.map((product) => product.category || 'Sin categoría')));
  const filteredProducts = products.filter((product) => {
    const query = productSearch.toLowerCase().trim();
    const matchesQuery = !query || product.name.toLowerCase().includes(query) || product.sku?.toLowerCase().includes(query) || (product.category || '').toLowerCase().includes(query);
    const matchesCategory = productCategoryFilter === 'Todos' || (product.category || 'Sin categoría') === productCategoryFilter;
    return matchesQuery && matchesCategory;
  });

  const filteredInventory = inventory.filter((item) => {
    const query = inventorySearch.toLowerCase().trim();
    return !query || item.name.toLowerCase().includes(query) || item.sku?.toLowerCase().includes(query);
  });

  const invoicesBySaleOrder = new Map(invoices.filter((invoice) => invoice.saleOrderId != null)
    .map((invoice) => [invoice.saleOrderId, invoice]));
  const filteredOrders = orders.filter((order) => {
    const query = salesSearch.toLowerCase().trim();
    const matchesQuery = !query || String(order.id).includes(query) || order.customer.toLowerCase().includes(query) || (order.product || '').toLowerCase().includes(query);
    const matchesStatus = salesStatusFilter === 'Todos' || order.status === salesStatusFilter;
    return matchesQuery && matchesStatus;
  });

  const filteredInvoices = invoices.filter((invoice) => {
    const query = invoiceSearch.toLowerCase().trim();
    const matchesQuery = !query || invoice.customerName.toLowerCase().includes(query) || invoice.number?.toLowerCase().includes(query);
    const matchesStatus = invoiceStatusFilter === 'Todos' || invoice.collectionStatus === invoiceStatusFilter;
    return matchesQuery && matchesStatus;
  });

  const collectedAmount = formatDecimal(dashboard?.collectedThisMonthExact);
  const collections = invoices.filter((invoice) => invoice.paymentStatus !== 'Pagada');
  const filteredCollections = collections.filter((item) => {
    const query = collectionSearch.toLowerCase().trim();
    const matchesQuery = !query || (item.customerName || '').toLowerCase().includes(query) || item.number?.toLowerCase().includes(query);
    const matchesStatus = collectionStatusFilter === 'Todos' || item.collectionStatus === collectionStatusFilter;
    return matchesQuery && matchesStatus;
  });

  const filteredReceipts = receipts.filter((receipt) => {
    const query = receiptSearch.toLowerCase().trim();
    return !query || String(receipt.id).includes(query) || String(receipt.invoiceId).toLowerCase().includes(query) || String(receipt.customerId).toLowerCase().includes(query);
  });

  const summaryCards = [
    {
      label: 'Clientes activos',
      value: dashboard?.customersCount ?? 'No disponible',
      tone: '#2563eb',
      subtitle: 'Base operativa actual',
    },
    {
      label: 'Productos en catálogo',
      value: dashboard?.productsCount ?? 'No disponible',
      tone: '#0f766e',
      subtitle: 'Disponibles para venta',
    },
    {
      label: 'Facturas pendientes',
      value: dashboard?.pendingInvoicesCount ?? 'No disponible',
      tone: '#d97706',
      subtitle: 'Requieren seguimiento',
    },
    {
      label: 'Cobrado este mes',
      value: collectedAmount === null ? 'No disponible' : '$' + collectedAmount,
      tone: '#7c3aed',
      subtitle: collectedAmount === null ? 'Facturación no informó el total'
        : `Facturas pagadas con registro de pago · Hora de Chile${dashboard.paidWithoutRegisteredDate > 0
          ? ` · Sin fecha: ${dashboard.paidWithoutRegisteredDate} fuera del cálculo` : ''}`,
    },
  ];

  const getAuthHeaders = () => {
    return token ? { Authorization: `Bearer ${token}` } : {};
  };

  const fetchWithAuth = async (url, options = {}) => {
    try {
      const response = await fetch(buildApiUrl(url), {
        ...options,
        headers: { ...getAuthHeaders(), ...(options.headers || {}) },
      });

      if (response.status === 401) {
        setStatusError('Sesión inválida. Inicia sesión de nuevo.');
        handleLogout();
      } else if (response.status === 403) {
        setStatusError('No tienes permiso para realizar esta acción.');
      }

      return response;
    } catch (error) {
      setStatusError('No se pudo conectar con el servicio.');
      throw error;
    }
  };

  const handleDownloadPdf = async (kind, id) => {
    if (downloadingPdf) return;
    setDownloadingPdf(`${kind}-${id}`);
    setStatusError('');
    try {
      const result = await downloadBusinessPdf(fetchWithAuth, kind, id);
      if (!result.ok && result.status !== 401 && result.status !== 403) {
        setStatusError(result.status === 404 ? 'El documento ya no está disponible.' : 'No se pudo descargar el PDF.');
      }
    } catch {
      setStatusError('No se pudo descargar el PDF. Intenta de nuevo.');
    } finally {
      setDownloadingPdf('');
    }
  };

  const renderPdfButton = (kind, id) => (
    <button
      type="button"
      disabled={Boolean(downloadingPdf)}
      onClick={() => handleDownloadPdf(kind, id)}
      aria-label={`Descargar PDF de ${kind} ${id}`}
      style={{ border: '1px solid #bfdbfe', borderRadius: '8px', padding: '0.55rem 0.75rem', background: '#eff6ff', color: '#1e3a8a', cursor: downloadingPdf ? 'wait' : 'pointer', fontWeight: 600, whiteSpace: 'nowrap' }}
    >
      {downloadingPdf === `${kind}-${id}` ? 'Descargando…' : 'Descargar PDF'}
    </button>
  );

  const handleApiError = (error) => {
    console.error(error);
    setStatusError('No se pudo conectar con el servicio. Intenta de nuevo más tarde.');
  };

  const fetchUserProfile = async () => {
    if (!token) {
      return;
    }

    try {
      const response = await fetchWithAuth('/api/auth/me');
      if (!response?.ok) {
        return;
      }

      const profile = await response.json();
      setUserName(profile.username.split('@')[0] || 'Operador');
      setUserRoles(profile.roles || []);
    } catch (error) {
      handleApiError(error);
    }
  };

  const refreshData = async () => {
    if (!token) {
      return;
    }

    try {
      const customersResponse = await fetchWithAuth('/api/customers');
      if (customersResponse?.ok) {
        const data = await customersResponse.json();
        setCustomers(data);
      }

      const productsResponse = await fetchWithAuth('/api/products');
      if (productsResponse?.ok) {
        const data = await productsResponse.json();
        setProducts(data);
      }

      const quoteRevision = quotationsRevision.current;
      const quotationsResponse = await fetchWithAuth('/api/quotations');
      if (quotationsResponse?.ok) {
        const data = await quotationsResponse.json();
        if (quoteRevision === quotationsRevision.current) setQuotations(data);
      }

      const invoiceSnapshot = invoiceRevision.current;
      const invoicesResponse = await fetchWithAuth('/api/invoices');
      if (invoicesResponse?.ok) {
        const data = await invoicesResponse.json();
        if (invoiceSnapshot === invoiceRevision.current) setInvoices(data);
      }

      const receiptsResponse = await fetchWithAuth('/api/receipts');
      if (receiptsResponse?.ok) {
        const data = await receiptsResponse.json();
        setReceipts(data);
      }

      const revision = inventoryRevision.current;
      const inventoryResponse = await fetchWithAuth('/api/inventory');
      if (inventoryResponse?.ok) {
        const data = await inventoryResponse.json();
        if (revision === inventoryRevision.current) setInventory(data);
      }

      const salesRevision = ordersRevision.current;
      const ordersResponse = await fetchWithAuth('/api/sales-orders');
      if (ordersResponse?.ok) {
        const currentOrders = await ordersResponse.json();
        if (salesRevision === ordersRevision.current) setOrders(currentOrders);
      }
    } catch (error) {
      handleApiError(error);
    }
  };

  useEffect(() => {
    fetch(buildApiUrl('/api/health'))
      .then((res) => {
        if (res.ok) {
          setMessage('Servicio operativo');
        } else {
          setMessage('Servicio no disponible');
        }
      })
      .catch(() => setMessage('Sin conexión'));

    if (token) {
      setStatusError('');
      fetchUserProfile();
      refreshData();
    }
  }, [token]);

  useEffect(() => {
    if (!token || activeView !== 'overview') return;
    let current = true;
    setDashboard(null);
    fetchWithAuth('/api/dashboard')
      .then((response) => response.ok ? response.json() : {})
      .then((data) => { if (current) setDashboard(data ?? {}); })
      .catch(() => { if (current) setDashboard({}); });
    return () => { current = false; };
  }, [token, activeView]);

  useEffect(() => {
    if (!token || activeView !== 'collections') return;
    let current = true;
    const revision = invoiceRevision.current;
    fetchWithAuth('/api/invoices')
      .then((response) => response?.ok ? response.json() : null)
      .then((data) => {
        if (current && revision === invoiceRevision.current && Array.isArray(data)) setInvoices(data);
      })
      .catch(() => { /* Keep the last visible list on a temporary network failure. */ });
    return () => { current = false; };
  }, [token, activeView]);

  useEffect(() => {
    if (!token || activeView !== 'receipts') return;
    const controller = new AbortController();
    let pending = false;

    const loadReceipts = async () => {
      if (pending) return;
      pending = true;
      try {
        const response = await fetch(buildApiUrl('/api/receipts'), {
          headers: { Authorization: `Bearer ${token}` },
          signal: controller.signal,
        });
        if (response.status === 401 && !controller.signal.aborted) {
          handleLogout();
          return;
        }
        if (response.ok) {
          const data = await response.json();
          if (!controller.signal.aborted) setReceipts(data);
        }
      } catch {
        // Keep the visible list and retry while the receipts view is open.
      } finally {
        pending = false;
      }
    };

    // Billing records payment before the asynchronous receipt is available.
    loadReceipts();
    const interval = setInterval(loadReceipts, 4000);
    return () => {
      controller.abort();
      clearInterval(interval);
    };
  }, [token, activeView]);

  useEffect(() => {
    if (!token) {
      return;
    }

    const interval = setInterval(() => {
      fetchUserProfile();
    }, 4 * 60 * 1000);

    return () => clearInterval(interval);
  }, [token]);


  const handleLogin = async (event) => {
    event.preventDefault();
    setAuthError('');
    setStatusError('');

    if (!email.trim() || !password.trim()) {
      setAuthError('Debes ingresar correo y contraseña');
      return;
    }

    try {
      const response = await fetch(buildApiUrl('/api/auth/login'), {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ username: email, password }),
      });

      if (!response.ok) {
        setAuthError('Credenciales incorrectas');
        return;
      }

      const data = await response.json();
      setToken(data.token);
      localStorage.setItem('bf-token', data.token);
      setIsAuthenticated(true);
      setFeedback('Bienvenido a BusinessFlow');
      await fetchUserProfile();
      await refreshData();
    } catch (error) {
      handleApiError(error);
    }
  };

  const handleLogout = () => {
    setToken('');
    localStorage.removeItem('bf-token');
    setIsAuthenticated(false);
    setEmail('');
    setPassword('');
    setActiveView('overview');
    reportRequest.current += 1;
    setSalesReport(null);
    setLoadingSalesReport(false);
    setReportFilter(initialReportFilter());
    setCustomers([]);
    setProducts([]);
    quotationsRevision.current += 1;
    setQuotations([]);
    setQuotationForm({ customerName: '', customerId: '', productId: '', quantity: '1' });
    invoiceRevision.current += 1;
    setInvoices([]);
    setInvoiceSaleId(null);
    setSaleInvoiceCustomerId('');
    setCancellingSaleId(null);
    setSaleCancelReason('');
    setSaleCancellation(null);
    setInventory([]);
    ordersRevision.current += 1;
    inventoryRevision.current += 1;
    setOrders([]);
    setOrderForm(initialOrder);
    setShowOrderForm(false);
    setSavingOrder(false);
    setReceipts([]);
    setDashboard(null);
    setUserRoles([]);
    setStatusError('');
    setAuthError('');
  };

  const handleCreateCustomer = async (event) => {
    event.preventDefault();

    try {
      const response = await fetchWithAuth('/api/customers', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(customerForm),
      });

      if (response?.ok) {
        const created = await response.json();
        setCustomers((current) => [created, ...current]);
        setCustomerForm({ name: '', rut: '', email: '' });
        setFeedback(`Cliente creado: ${created.name}`);
        setActiveView('customers');
      } else if (response) {
        setStatusError('No fue posible crear el cliente. Verifica tus permisos.');
      }
    } catch (error) {
      handleApiError(error);
    }
  };

  const handleCreateQuotation = async (event) => {
    event.preventDefault();
    if (!isAdmin || quotationRequestInFlight.current) return;
    quotationRequestInFlight.current = true;
    setSavingQuotation(true);
    setStatusError('');
    setFeedback('');
    try {
      const response = await fetchWithAuth('/api/quotations', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ ...quotationForm, customerId: quotationForm.customerId === 'prospect' ? null : Number(quotationForm.customerId), productId: Number(quotationForm.productId),
          quantity: Number(quotationForm.quantity) }),
      });
      if (!response?.ok) {
        const details = await response?.json().catch(() => null);
        setStatusError(details?.message || 'No se pudo crear la cotización.');
        return;
      }
      const created = await response.json();
      quotationsRevision.current += 1;
      setQuotations((current) => [created, ...current.filter(item => item.id !== created.id)]);
      setQuotationForm({ customerName: '', customerId: '', productId: '', quantity: '1' });
      setFeedback('Cotización registrada con precio de catálogo.');
    } catch (error) {
      handleApiError(error);
    } finally {
      quotationRequestInFlight.current = false;
      setSavingQuotation(false);
    }
  };

  const handleConvertQuotation = async (quotation) => {
    if (!isAdmin || quotationRequestInFlight.current || !quotation.convertible) return;
    quotationRequestInFlight.current = true;
    setConvertingQuotation(quotation.id);
    setStatusError('');
    setFeedback('');
    try {
      const response = await fetchWithAuth('/api/quotations/' + quotation.id + '/convert', { method: 'POST' });
      if (!response?.ok) {
        const details = await response?.json().catch(() => null);
        setStatusError(details?.message || 'No se pudo convertir. Revisa el listado antes de reintentar.');
        return;
      }
      const order = await response.json();
      quotationsRevision.current += 1;
      ordersRevision.current += 1;
      setQuotations(current => current.map(item => item.id === quotation.id
        ? { ...item, saleId: order.id, convertible: false } : item));
      setOrders(current => [order, ...current.filter(existing => existing.id !== order.id)]);
      setSalesSearch('');
      setSalesStatusFilter('Todos');
      setActiveView('sales');
      setFeedback('Cotización vinculada a orden #' + order.id + '. Sin descuento de stock hasta confirmar.');
    } catch (error) {
      handleApiError(error);
    } finally {
      quotationRequestInFlight.current = false;
      setConvertingQuotation(null);
    }
  };

  const handleCreateOrder = async (event) => {
    event.preventDefault();
    if (!isAdmin || savingOrder) return;
    setSavingOrder(true);
    setStatusError('');
    setFeedback('');
    try {
      const response = await fetchWithAuth('/api/sales-orders', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ ...orderForm, customerId: orderForm.customerId === 'prospect' ? null : Number(orderForm.customerId), productId: Number(orderForm.productId), quantity: Number(orderForm.quantity) }),
      });
      if (!response?.ok) {
        const details = await response?.json().catch(() => null);
        setStatusError(details?.message || 'No se pudo guardar la orden. Revisa el listado antes de volver a intentarlo.');
        return;
      }
      const order = await response.json();
      ordersRevision.current += 1;
      setOrders((current) => [order, ...current.filter((existing) => existing.id !== order.id)]);
      setOrderForm(initialOrder);
      setShowOrderForm(false);
      setFeedback('Orden de venta creada.');
    } catch (error) {
      handleApiError(error);
    } finally {
      setSavingOrder(false);
    }
  };

  const handleConfirmOrder = async (order) => {
    if (!isAdmin || orderConfirmationInFlight.current) return;
    if (!window.confirm(`¿Confirmar la orden #${order.id} y descontar ${order.quantity} unidades del SKU ${order.sku}?`)) return;
    orderConfirmationInFlight.current = true;
    setConfirmingOrder(order.id);
    setStatusError('');
    setFeedback('');
    try {
      const response = await fetchWithAuth(`/api/sales-orders/${order.id}/confirm`, { method: 'POST' });
      if (!response?.ok) {
        if (response?.status === 401 || response?.status === 403) return;
        const problem = await response?.json().catch(() => null);
        setStatusError(problem?.message || 'No se pudo confirmar la orden. Revisa el listado antes de reintentar.');
        return;
      }
      const confirmed = await response.json();
      ordersRevision.current += 1;
      setOrders((current) => current.map((item) => item.id === confirmed.id ? confirmed : item));
      setFeedback('Orden confirmada. Se descontó el stock una sola vez.');
      const stockRevision = ++inventoryRevision.current;
      try {
        const stockResponse = await fetchWithAuth('/api/inventory');
        if (!stockResponse?.ok) throw new Error('Inventario no disponible');
        const currentInventory = await stockResponse.json();
        if (stockRevision === inventoryRevision.current) setInventory(currentInventory);
      } catch {
        setStatusError('La orden quedó confirmada. Recarga para consultar el stock actualizado.');
      }
    } catch {
      setStatusError('No se pudo verificar la confirmación. Recarga el listado antes de reintentar.');
    } finally {
      orderConfirmationInFlight.current = false;
      setConfirmingOrder(null);
    }
  };

  const handleCancelSale = async (event, order) => {
    event.preventDefault();
    const reason = saleCancelReason.trim();
    if (!isAdmin || !order.cancellationEligible || cancellationInFlight.current || !reason || reason.length > 255) return;
    cancellationInFlight.current = true;
    setSavingCancellation(true);
    setStatusError('');
    setFeedback('');
    try {
      const response = await fetchWithAuth(`/api/sales-orders/${order.id}/cancel`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ reason, confirmed: true }),
      });
      if (!response?.ok) {
        if (response?.status === 401 || response?.status === 403) return;
        const problem = await response?.json().catch(() => null);
        setStatusError(problem?.message || 'No se pudo confirmar la anulación. Recarga antes de reintentar.');
        return;
      }
      const result = await response.json();
      if (localStorage.getItem('bf-token') !== token) return;
      ordersRevision.current += 1;
      setOrders((current) => current.map((item) => item.id === result.order.id ? result.order : item));
      setSaleCancellation(result);
      setCancellingSaleId(null);
      setSaleCancelReason('');
      setFeedback(result.restoredQuantity > 0 ? 'Venta anulada y stock repuesto.' : 'Borrador anulado sin mover stock.');
      if (result.restoredQuantity > 0) {
        const stockRevision = ++inventoryRevision.current;
        try {
          const stockResponse = await fetchWithAuth('/api/inventory');
          if (!stockResponse?.ok) throw new Error('Inventario no disponible');
          const currentInventory = await stockResponse.json();
          if (stockRevision === inventoryRevision.current) setInventory(currentInventory);
        } catch {
          setStatusError('La orden quedó anulada. Recarga para consultar el stock actualizado.');
        }
      }
    } catch {
      setStatusError('No se verificó la anulación. Recarga o reintenta con el mismo motivo.');
    } finally {
      cancellationInFlight.current = false;
      setSavingCancellation(false);
    }
  };

  const handleReadSaleCancellation = async (id) => {
    if (!isAdmin) return;
    try {
      const response = await fetchWithAuth(`/api/sales-orders/${id}/cancellation`);
      if (response?.ok && localStorage.getItem('bf-token') === token) setSaleCancellation(await response.json());
    } catch (error) {
      handleApiError(error);
    }
  };

  const handleIssueSaleInvoice = async (event, order) => {
    event.preventDefault();
    if (!isAdmin || saleInvoiceInFlight.current || !order.inventoryApplied || order.status !== 'Confirmada') return;
    const customerId = order.customerId == null ? Number(saleInvoiceCustomerId) : Number(order.customerId);
    if (!Number.isSafeInteger(customerId) || customerId <= 0 || !customers.some((item) => item.id === customerId)) {
      setStatusError('Selecciona un cliente registrado.');
      return;
    }
    saleInvoiceInFlight.current = true;
    setIssuingSaleInvoice(true);
    setStatusError('');
    setFeedback('');
    try {
      const response = await fetchWithAuth(`/api/invoices/from-sale/${order.id}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ customerId }),
      });
      if (!response?.ok) {
        if (response?.status === 401 || response?.status === 403) return;
        const problem = await response?.json().catch(() => null);
        setStatusError(problem?.message || 'No se confirmó la emisión. Revisa el listado antes de reintentar.');
        return;
      }
      const invoice = await response.json();
      if (localStorage.getItem('bf-token') !== token) return;
      invoiceRevision.current += 1;
      setInvoices((current) => [invoice, ...current.filter((existing) => existing.id !== invoice.id)]);
      setInvoiceSaleId(null);
      setSaleInvoiceCustomerId('');
      setFeedback(`Factura interna ${invoice.number} vinculada a la orden #${order.id}.`);
    } catch {
      setStatusError('No se pudo verificar la emisión. Puedes volver a intentar con el mismo cliente.');
    } finally {
      saleInvoiceInFlight.current = false;
      setIssuingSaleInvoice(false);
    }
  };

  const handleCreateInvoice = async (event) => {
    event.preventDefault();

    try {
      const response = await fetchWithAuth('/api/invoices', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          customerId: Number(invoiceForm.customerId),
          total: invoiceForm.total.replace(',', '.'),
        }),
      });

      if (response?.ok) {
        const created = await response.json();
        setInvoices((current) => [created, ...current]);
        setInvoiceForm({ customerId: '', total: '0' });
        setFeedback(`Factura emitida: ${created.number}`);
        setActiveView('invoices');
      } else if (response) {
        setStatusError('No fue posible emitir la factura. Verifica tus permisos.');
      }
    } catch (error) {
      handleApiError(error);
    }
  };

  const handleCreateReceipt = async (event) => {
    event.preventDefault();

    try {
      const response = await fetchWithAuth('/api/receipts', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          invoiceId: receiptForm.invoiceId,
        }),
      });

      if (response?.ok) {
        const created = await response.json();
        setReceipts((current) => [created, ...current.filter(row => row.id !== created.id)]);
        setReceiptForm({ invoiceId: '' });
        setFeedback(`Boleta recuperada: ${created.id}`);
        setActiveView('receipts');
      } else if (response) {
        const details = await response.json().catch(() => null);
        setStatusError(details?.message || 'No fue posible recuperar la boleta: comprueba que la factura tenga un pago registrado.');
      }
    } catch (error) {
      handleApiError(error);
    }
  };

  const handleUpdatePaymentStatus = async (invoiceId, paymentStatus) => {
    try {
      const response = await fetchWithAuth(`/api/invoices/${invoiceId}/payment-status`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ paymentStatus }),
      });

      if (response?.ok) {
        const updated = await response.json();
        invoiceRevision.current += 1;
        setInvoices((current) => current.map((invoice) => (invoice.id === updated.id ? updated : invoice)));
        setPaymentStatusMap((current) => ({ ...current, [updated.id]: updated.paymentStatus }));
        setFeedback(`Estado de pago actualizado: ${updated.paymentStatus}`);
      } else if (response) {
        const details = await response.json().catch(() => null);
        setStatusError(details?.message || 'No fue posible actualizar el estado de pago. Verifica tus permisos.');
      }
    } catch (error) {
      handleApiError(error);
    }
  };

  const handleStartCustomerEdit = (customer) => {
    setEditingCustomerId(customer.id);
    setCustomerEditForm({ name: customer.name, rut: customer.rut, email: customer.email });
  };

  const handleCustomerActivation = async (customer) => {
    try {
      const response = await fetchWithAuth(`/api/customers/${customer.id}/active`, {
        method: 'PUT', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ active: !customer.active }),
      });
      if (!response?.ok) {
        const details = await response?.json().catch(() => null);
        setStatusError(details?.message || 'No fue posible cambiar el estado del cliente.');
        return;
      }
      const updated = await response.json();
      setCustomers(current => current.map(row => row.id === updated.id ? updated : row));
      setFeedback(updated.active ? 'Cliente reactivado.' : 'Cliente archivado. Se conserva su historial.');
    } catch (error) { handleApiError(error); }
  };

  const handleCancelCustomerEdit = () => {
    setEditingCustomerId(null);
    setCustomerEditForm({ name: '', rut: '', email: '' });
  };

  const handleSaveCustomerEdit = async (customerId) => {
    try {
      const response = await fetchWithAuth(`/api/customers/${customerId}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify(customerEditForm),
      });

      if (response?.ok) {
        const updated = await response.json();
        setCustomers((current) => current.map((customer) => (customer.id === updated.id ? updated : customer)));
        setEditingCustomerId(null);
        setCustomerEditForm({ name: '', rut: '', email: '' });
        setFeedback(`Cliente actualizado: ${updated.name}`);
      } else if (response) {
        setStatusError('No fue posible actualizar el cliente.');
      }
    } catch (error) {
      handleApiError(error);
    }
  };

  const handleInventoryMovement = async () => {
    if (!isAdmin || movementInFlight.current) return;
    setStatusError('');
    setFeedback('');

    const { type } = inventoryMovement;
    const sku = inventoryMovement.sku.trim();
    const quantityInput = inventoryMovement.quantity.trim();
    const quantity = Number(quantityInput);
    if (!sku || sku.length > 255 || !/^\d+$/.test(quantityInput)
        || !Number.isInteger(quantity) || quantity <= 0 || quantity > 2147483647) {
      setStatusError('Ingresa el SKU exacto y una cantidad entera mayor que cero.');
      return;
    }

    movementInFlight.current = true;
    setSavingInventoryMovement(true);
    try {
      const response = await fetchWithAuth('/api/inventory/movements', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ sku, type, quantity }),
      });
      if (!response.ok) {
        if (response.status === 401 || response.status === 403) return;
        if ([400, 404, 409].includes(response.status)) {
          const problem = await response.json().catch(() => null);
          setStatusError(problem?.message || 'El servidor rechazó el movimiento.');
          return;
        }
        setStatusError('No se pudo confirmar el movimiento. Recarga el inventario antes de reintentar.');
        return;
      }
      const confirmed = await response.json();
      inventoryRevision.current += 1;
      setInventory((current) => current.some((item) => item.id === confirmed.id)
        ? current.map((item) => item.id === confirmed.id ? confirmed : item)
        : [...current, confirmed]);
      setInventoryMovement({ sku: '', type: 'IN', quantity: '' });
      setFeedback('Movimiento de inventario registrado.');
    } catch {
      setStatusError('No se pudo confirmar el movimiento. Recarga el inventario antes de reintentar.');
    } finally {
      movementInFlight.current = false;
      setSavingInventoryMovement(false);
    }
  };

  const handleStartProductEdit = (product) => {
    setEditingProductId(product.id);
    setProductEditForm({ name: product.name, sku: product.sku, price: String(product.price) });
  };

  const handleCancelProductEdit = () => {
    setEditingProductId(null);
    setProductEditForm({ name: '', sku: '', price: '' });
  };

  const handleSaveProductEdit = async (productId) => {
    try {
      const response = await fetchWithAuth(`/api/products/${productId}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({
          ...productEditForm,
          price: Number(productEditForm.price),
        }),
      });

      if (response?.ok) {
        const updated = await response.json();
        setProducts((current) => current.map((product) => (product.id === updated.id ? updated : product)));
        setEditingProductId(null);
        setProductEditForm({ name: '', sku: '', price: '' });
        setFeedback(`Producto actualizado: ${updated.name}`);
      } else if (response) {
        setStatusError('No fue posible actualizar el producto.');
      }
    } catch (error) {
      handleApiError(error);
    }
  };

  const handleStartInvoiceEdit = (invoice) => {
    setEditingInvoiceId(invoice.id);
    setInvoiceEditForm({ customerId: String(invoice.customerId ?? ''), total: invoice.totalExact ?? '' });
  };

  const handleCancelInvoiceEdit = () => {
    setEditingInvoiceId(null);
    setInvoiceEditForm({ customerId: '', total: '' });
  };

  const handleSaveInvoiceEdit = async (invoiceId) => {
    try {
      const response = await fetchWithAuth(`/api/invoices/${invoiceId}`, {
        method: 'PUT',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ customerId: Number(invoiceEditForm.customerId), total: invoiceEditForm.total.replace(',', '.') }),
      });

      if (response?.ok) {
        const updated = await response.json();
        setInvoices((current) => current.map((invoice) => (invoice.id === updated.id ? updated : invoice)));
        setEditingInvoiceId(null);
        setInvoiceEditForm({ customerId: '', total: '' });
        setFeedback(`Factura actualizada: ${updated.number}`);
      } else if (response) {
        const details = await response.json().catch(() => null);
        setStatusError(details?.message || 'No fue posible actualizar la factura.');
      }
    } catch (error) {
      handleApiError(error);
    }
  };

  const loadSalesReport = async (page = 0, filters = reportFilter) => {
    const revision = ++reportRequest.current;
    setLoadingSalesReport(true);
    setStatusError('');
    setSalesReport(null);
    try {
      const params = new URLSearchParams({ from: filters.from, to: filters.to,
        customerId: String(filters.customerId), status: filters.status, page: String(page) });
      const response = await fetchWithAuth('/api/sales-orders/report?' + params.toString());
      if (revision !== reportRequest.current) return;
      if (!response?.ok) {
        const details = await response?.json().catch(() => null);
        setStatusError(details?.message || 'Reporte de ventas no disponible.');
        return;
      }
      const result = await response.json();
      if (revision === reportRequest.current) setSalesReport(result);
    } catch (error) {
      if (revision === reportRequest.current) handleApiError(error);
    } finally {
      if (revision === reportRequest.current) setLoadingSalesReport(false);
    }
  };

  const getSectionTitle = () => {
    const item = navItems.find((entry) => entry.key === activeView);
    return item ? item.label : 'Resumen';
  };

  return (
    <div style={{ minHeight: '100vh', fontFamily: 'Inter, sans-serif', background: '#0b1120', color: '#e2e8f0' }}>
      {!isAuthenticated ? (
        <div style={{ minHeight: '100vh', display: 'flex', alignItems: 'center', justifyContent: 'center', padding: '2rem' }}>
          <form
            onSubmit={handleLogin}
            style={{ width: '100%', maxWidth: '440px', background: '#111827', borderRadius: '20px', padding: '2rem', boxShadow: '0 28px 90px rgba(15, 23, 42, 0.25)' }}
          >
            <p style={{ margin: 0, fontSize: '0.85rem', letterSpacing: '0.2em', textTransform: 'uppercase', color: '#818cf8' }}>BusinessFlow</p>
            <h1 style={{ margin: '0.35rem 0 0.5rem', fontSize: '1.8rem', color: '#f8fafc' }}>Accede a tu panel</h1>
            <p style={{ margin: '0 0 1.25rem', color: '#94a3b8' }}>Demo de producto con navegación, métricas y módulos operativos.</p>

            <label style={{ display: 'block', marginBottom: '0.4rem', fontWeight: 600, color: '#e2e8f0' }}>Correo</label>
            <input
              type="email"
              value={email}
              onChange={(event) => setEmail(event.target.value)}
              placeholder="tu@empresa.cl"
              style={{ width: '100%', padding: '0.8rem 0.9rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', marginBottom: '0.9rem', background: '#0f172a', color: '#e2e8f0' }}
            />

            <label style={{ display: 'block', marginBottom: '0.4rem', fontWeight: 600, color: '#e2e8f0' }}>Contraseña</label>
            <input
              type="password"
              value={password}
              onChange={(event) => setPassword(event.target.value)}
              placeholder="••••••••"
              style={{ width: '100%', padding: '0.8rem 0.9rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', marginBottom: '1rem', background: '#0f172a', color: '#e2e8f0' }}
            />

            {authError && (
              <div style={{ marginBottom: '1rem', color: '#dc2626', fontWeight: 600 }}>{authError}</div>
            )}

            <button
              type="submit"
              style={{ width: '100%', border: 'none', borderRadius: '10px', padding: '0.9rem 1rem', background: '#2563eb', color: 'white', fontWeight: 700, cursor: 'pointer' }}
            >
              Entrar al panel
            </button>
          </form>
        </div>
      ) : (
        <div style={{ display: 'flex', flexWrap: 'wrap', minHeight: '100vh' }}>
          <aside style={{ width: 'min(300px, 100%)', background: 'linear-gradient(180deg, #060b16 0%, #0f172a 100%)', color: 'white', padding: '1.75rem', display: 'flex', flexDirection: 'column', gap: '1.5rem', borderRight: '1px solid rgba(148, 163, 184, 0.16)', boxShadow: '10px 0 40px rgba(15, 23, 42, 0.18)' }}>
            <div>
              <p style={{ margin: 0, fontSize: '0.75rem', letterSpacing: '0.22em', textTransform: 'uppercase', opacity: 0.65 }}>BusinessFlow</p>
              <h2 style={{ margin: '0.4rem 0 0', fontSize: '1.35rem', lineHeight: 1.1 }}>ERP para PYMEs</h2>
              <p style={{ margin: '0.85rem 0 0', fontSize: '0.85rem', color: '#94a3b8', lineHeight: 1.5 }}>
                Controla clientes, ventas, inventario y cobranzas desde un panel central.
              </p>
            </div>

            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '0.5rem', padding: '0.95rem 1rem', borderRadius: '18px', background: 'rgba(255,255,255,0.04)', border: '1px solid rgba(148, 163, 184, 0.12)' }}>
              <div>
                <p style={{ margin: 0, fontSize: '0.75rem', color: '#94a3b8', textTransform: 'uppercase', letterSpacing: '0.18em' }}>Balance</p>
                <strong style={{ display: 'block', marginTop: '0.35rem', fontSize: '1.1rem', color: '#fff' }}>+28%</strong>
              </div>
              <div style={{ width: '56px', height: '56px', display: 'grid', placeItems: 'center', borderRadius: '16px', background: 'rgba(124, 58, 237, 0.16)' }}>
                <span style={{ fontSize: '1.35rem' }}>💹</span>
              </div>
            </div>

            <nav style={{ display: 'grid', gap: '0.5rem' }}>
              {navItems.map((item) => {
                const active = activeView === item.key;
                return (
                  <button
                    key={item.key}
                    onClick={() => setActiveView(item.key)}
                    style={{
                      width: '100%',
                      textAlign: 'left',
                      border: 'none',
                      borderLeft: active ? '4px solid #7c3aed' : '4px solid transparent',
                      borderRadius: '16px',
                      padding: '0.95rem 1rem',
                      background: active ? 'rgba(124, 58, 237, 0.14)' : 'rgba(255,255,255,0.03)',
                      color: active ? '#ffffff' : '#cbd5e1',
                      cursor: 'pointer',
                      fontWeight: 700,
                      display: 'flex',
                      alignItems: 'center',
                      gap: '0.85rem',
                      transition: 'all 180ms ease',
                    }}
                  >
                    <span style={{ width: '2.3rem', height: '2.3rem', display: 'grid', placeItems: 'center', borderRadius: '999px', background: active ? '#7c3aed' : 'rgba(255,255,255,0.08)', color: active ? '#fff' : '#a5b4fc', fontSize: '1rem' }}>
                      {item.icon}
                    </span>
                    <span>{item.label}</span>
                  </button>
                );
              })}
            </nav>

            <div style={{ marginTop: 'auto', padding: '1.15rem 1rem', borderRadius: '18px', background: 'rgba(255,255,255,0.05)', border: '1px solid rgba(148, 163, 184, 0.12)' }}>
              <p style={{ margin: 0, fontSize: '0.78rem', color: '#94a3b8' }}>Conectado como</p>
              <strong style={{ display: 'block', margin: '0.45rem 0 0', fontSize: '1rem', color: '#fff' }}>{userName}</strong>
              <p style={{ margin: '0.35rem 0 0', fontSize: '0.82rem', opacity: 0.8 }}>Rol: {isAdmin ? 'Administrador' : 'Usuario'}</p>
            </div>
          </aside>

          <main style={{ flex: 1, minHeight: '100vh', width: '100%', padding: '1.5rem 1.75rem', maxWidth: '1440px', margin: '0 auto', background: '#0b1120' }}>
            <header style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', gap: '1rem', marginBottom: '1.75rem', flexWrap: 'wrap', padding: '1.5rem', borderRadius: '24px', background: '#111827', border: '1px solid rgba(148, 163, 184, 0.14)', boxShadow: '0 22px 60px rgba(15, 23, 42, 0.06)' }}>
              <div>
                <div style={{ display: 'inline-flex', alignItems: 'center', gap: '0.5rem', padding: '0.45rem 0.85rem', borderRadius: '999px', background: 'rgba(99, 102, 241, 0.18)', color: '#e0e7ff', fontWeight: 700, fontSize: '0.8rem', marginBottom: '0.55rem', letterSpacing: '0.08em' }}>
                  <span>●</span>
                  Panel operativo BusinessFlow
                </div>
                <p style={{ margin: 0, fontSize: '0.95rem', color: '#475569', lineHeight: 1.6 }}>Visión general de ventas, clientes y cobranzas</p>
                <h1 style={{ margin: '0.8rem 0 0', fontSize: '2rem', lineHeight: 1.1 }}>{getSectionTitle()}</h1>
              </div>
              <div style={{ display: 'flex', alignItems: 'center', gap: '0.85rem', flexWrap: 'wrap' }}>
                <div style={{ padding: '0.85rem 1rem', borderRadius: '16px', background: '#111827', border: '1px solid rgba(148, 163, 184, 0.22)', color: '#e2e8f0', fontWeight: 600, minWidth: '170px' }}>
                  <div style={{ fontSize: '0.75rem', color: '#94a3b8', marginBottom: '0.3rem' }}>Estado</div>
                  <div>{message}</div>
                </div>
                <button
                  onClick={handleLogout}
                  style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '14px', padding: '0.85rem 1.1rem', background: '#1f2937', cursor: 'pointer', fontWeight: 700, color: '#e2e8f0', boxShadow: '0 10px 24px rgba(15, 23, 42, 0.16)' }}
                >
                  Cerrar sesión
                </button>
              </div>
            </header>

            {statusError ? (
              <div style={{ marginBottom: '1rem', padding: '0.9rem 1rem', borderRadius: '10px', background: '#fee2e2', color: '#b91c1c' }}>
                {statusError}
              </div>
            ) : null}
            {feedback ? (
              <div style={{ marginBottom: '1rem', padding: '0.9rem 1rem', borderRadius: '10px', background: '#dcfce7', color: '#166534' }}>
                {feedback}
              </div>
            ) : null}

            {activeView === 'overview' ? (
              <>
                {dashboard ? (
                  <>
                    <section style={{ display: 'grid', gap: '1rem', gridTemplateColumns: 'repeat(auto-fit, minmax(220px, 1fr))', marginBottom: '1.5rem' }}>
                      {summaryCards.map((card) => (
                        <article key={card.label} style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', padding: '1rem', background: '#111827', boxShadow: '0 12px 30px rgba(15, 23, 42, 0.16)' }}>
                          <div style={{ color: card.tone, fontSize: '0.78rem', fontWeight: 700, textTransform: 'uppercase', letterSpacing: '0.08em' }}>{card.label}</div>
                          <p style={{ fontSize: '1.55rem', fontWeight: 800, margin: '0.35rem 0 0.2rem', color: '#f8fafc' }}>{card.value}</p>
                          <p style={{ margin: 0, color: '#94a3b8', fontSize: '0.9rem' }}>{card.subtitle}</p>
                        </article>
                      ))}
                    </section>

                    <section style={{ display: 'grid', gap: '1rem', gridTemplateColumns: '1.4fr 1fr', marginBottom: '1.5rem' }}>
                      <article style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', padding: '1.2rem', background: 'linear-gradient(135deg, #111827, #1e293b)', color: 'white' }}>
                        <p style={{ margin: 0, opacity: 0.8, fontSize: '0.9rem' }}>Resumen ejecutivo</p>
                        <h2 style={{ margin: '0.35rem 0 0.6rem', fontSize: '1.25rem' }}>Tu operación comercial está más ordenada</h2>
                        <p style={{ margin: 0, lineHeight: 1.6, opacity: 0.92 }}>
                          El panel combina métricas de clientes, facturación y stock para que el equipo tenga una vista rápida del estado del negocio.
                        </p>
                      </article>

                      <article style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', padding: '1.2rem', background: '#111827' }}>
                        <h3 style={{ marginTop: 0, marginBottom: '0.8rem', color: '#f8fafc' }}>Acciones rápidas</h3>
                        <div style={{ display: 'grid', gap: '0.7rem' }}>
                          <div style={{ padding: '0.8rem', borderRadius: '12px', background: '#1e293b', color: '#a5b4fc', fontWeight: 700 }}>Revisar facturas pendientes</div>
                          <div style={{ padding: '0.8rem', borderRadius: '12px', background: '#172554', color: '#60a5fa', fontWeight: 700 }}>Actualizar catálogo de productos</div>
                          <div style={{ padding: '0.8rem', borderRadius: '12px', background: '#1f2937', color: '#fbbf24', fontWeight: 700 }}>Preparar seguimiento a clientes</div>
                        </div>
                      </article>
                    </section>

                    <section style={{ display: 'grid', gap: '1rem', gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))' }}>
                      <article style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', padding: '1rem', background: '#111827' }}>
                        <h3 style={{ marginTop: 0, color: '#f8fafc' }}>Clientes recientes</h3>
                        {recentCustomers.length > 0 ? recentCustomers.map((customer) => (
                          <p key={customer.id} style={{ margin: '0.35rem 0', color: '#cbd5e1' }}>{customer.name}</p>
                        )) : <p style={{ margin: 0, color: '#94a3b8' }}>Sin clientes registrados</p>}
                      </article>
                      <article style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', padding: '1rem', background: '#111827' }}>
                        <h3 style={{ marginTop: 0, color: '#f8fafc' }}>Productos destacados</h3>
                        {recentProducts.length > 0 ? recentProducts.map((product) => (
                          <p key={product.id} style={{ margin: '0.35rem 0', color: '#cbd5e1' }}>{product.name}</p>
                        )) : <p style={{ margin: 0, color: '#94a3b8' }}>Sin productos registrados</p>}
                      </article>
                      <article style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', padding: '1rem', background: '#111827' }}>
                        <h3 style={{ marginTop: 0, color: '#f8fafc' }}>Últimas facturas</h3>
                        {recentInvoices.length > 0 ? recentInvoices.map((invoice) => (
                          <p key={invoice.id} style={{ margin: '0.35rem 0', color: '#cbd5e1' }}>{invoice.number} · {invoice.paymentStatus}</p>
                        )) : <p style={{ margin: 0, color: '#94a3b8' }}>Sin facturas recientes</p>}
                      </article>
                    </section>
                  </>
                ) : (
                  <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '14px', padding: '1rem', background: '#111827', marginBottom: '1.5rem' }}>
                    <h2 style={{ marginTop: 0, color: '#f8fafc' }}>Cargando datos del dashboard...</h2>
                    <p style={{ margin: 0, color: '#94a3b8' }}>Esperando respuesta del servicio para mostrar tus métricas.</p>
                  </section>
                )}
              </>
            ) : null}

            {activeView === 'customers' ? (
              <>
                <div style={{ display: 'grid', gap: '0.8rem', marginBottom: '1rem' }}>
                  <form onSubmit={handleCreateCustomer} style={{ display: 'grid', gap: '0.8rem', border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '14px', padding: '1rem', background: '#111827' }}>
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                      <h2 style={{ margin: 0, color: '#f8fafc' }}>Agregar cliente</h2>
                      {!isAdmin && <span style={{ color: '#7c3aed', fontWeight: 700 }}>Solo administradores</span>}
                    </div>
                    <input disabled={!isAdmin} value={customerForm.name} onChange={(event) => setCustomerForm({ ...customerForm, name: event.target.value })} placeholder="Nombre" style={{ padding: '0.8rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: !isAdmin ? '#1f2937' : '#0f172a', color: '#e2e8f0' }} />
                    <input disabled={!isAdmin} value={customerForm.rut} onChange={(event) => setCustomerForm({ ...customerForm, rut: event.target.value })} placeholder="RUT" style={{ padding: '0.8rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: !isAdmin ? '#1f2937' : '#0f172a', color: '#e2e8f0' }} />
                    <input disabled={!isAdmin} value={customerForm.email} onChange={(event) => setCustomerForm({ ...customerForm, email: event.target.value })} placeholder="Correo" style={{ padding: '0.8rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: !isAdmin ? '#1f2937' : '#0f172a', color: '#e2e8f0' }} />
                    <button disabled={!isAdmin} type="submit" style={{ border: 'none', borderRadius: '10px', padding: '0.8rem 1rem', background: isAdmin ? '#2563eb' : '#94a3b8', color: 'white', fontWeight: 700, cursor: isAdmin ? 'pointer' : 'not-allowed' }}>Guardar cliente</button>
                  </form>

                  <div style={{ display: 'flex', gap: '0.8rem', alignItems: 'center' }}>
                    <input
                      value={customerSearch}
                      onChange={(event) => setCustomerSearch(event.target.value)}
                      placeholder="Buscar por nombre o RUT"
                      style={{ flex: 1, padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                    />
                  </div>
                </div>

                <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', overflow: 'hidden', background: '#111827', boxShadow: '0 18px 45px rgba(15, 23, 42, 0.16)' }}>
                  <div style={{ background: '#111827', padding: '1rem 1.2rem', borderBottom: '1px solid rgba(148, 163, 184, 0.16)', display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <div>
                      <h2 style={{ margin: 0, color: '#f8fafc' }}>Listado de clientes</h2>
                      <p style={{ margin: '0.2rem 0 0', color: '#94a3b8' }}>Seguimiento comercial y contacto principal</p>
                    </div>
                    <span style={{ padding: '0.4rem 0.7rem', borderRadius: '999px', background: '#172b4d', color: '#a5b4fc', fontWeight: 700 }}>{filteredCustomers.length} registros</span>
                  </div>
                  <div style={{ overflowX: 'auto' }}>
                    <table style={{ width: '100%', borderCollapse: 'collapse' }}>
                      <thead style={{ background: '#111827' }}>
                        <tr>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Cliente</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>RUT</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Correo</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Acción</th>
                        </tr>
                      </thead>
                      <tbody>
                        {filteredCustomers.map((customer) => (
                          editingCustomerId === customer.id ? (
                            <tr key={customer.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                              <td colSpan="4" style={{ padding: '0.85rem 1rem' }}>
                                <div style={{ display: 'grid', gap: '0.6rem', gridTemplateColumns: 'repeat(auto-fit, minmax(140px, 1fr))' }}>
                                          <input value={customerEditForm.name} onChange={(event) => setCustomerEditForm({ ...customerEditForm, name: event.target.value })} placeholder="Nombre" style={{ padding: '0.7rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }} />
                                  <input readOnly title="El RUT identifica al cliente; no puede sustituirse" value={customerEditForm.rut} placeholder="RUT" style={{ padding: '0.7rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }} />
                                  <input value={customerEditForm.email} onChange={(event) => setCustomerEditForm({ ...customerEditForm, email: event.target.value })} placeholder="Correo" style={{ padding: '0.7rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }} />
                                  <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'center' }}>
                                    <button onClick={() => handleSaveCustomerEdit(customer.id)} style={{ border: 'none', borderRadius: '8px', padding: '0.6rem 0.8rem', background: '#2563eb', color: 'white', fontWeight: 700, cursor: 'pointer' }}>Guardar</button>
                                    <button onClick={handleCancelCustomerEdit} style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '8px', padding: '0.6rem 0.8rem', background: '#1f2937', color: '#e2e8f0', cursor: 'pointer' }}>Cancelar</button>
                                  </div>
                                </div>
                              </td>
                            </tr>
                          ) : (
                            <tr key={customer.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                              <td style={{ padding: '0.85rem 1rem', fontWeight: 600 }}>{customer.name}</td>
                              <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{customer.rut}</td>
                              <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{customer.email}</td>
                              <td style={{ padding: '0.85rem 1rem' }}>
                                <div style={{ display:'flex', gap:'0.5rem', flexWrap:'wrap' }}>
                                <span>{customer.active === false ? 'Archivado' : 'Activo'}</span>
                                <button disabled={!isAdmin} onClick={() => handleCustomerActivation(customer)}>{customer.active === false ? 'Reactivar' : 'Archivar'}</button>
                                <button disabled={!isAdmin} onClick={() => handleStartCustomerEdit(customer)} style={{ border: 'none', borderRadius: '8px', padding: '0.55rem 0.75rem', background: isAdmin ? '#0f766e' : '#94a3b8', color: 'white', cursor: isAdmin ? 'pointer' : 'not-allowed', fontWeight: 600 }}>Editar</button>
                                </div>
                              </td>
                            </tr>
                          )
                        ))}
                      </tbody>
                    </table>
                  </div>
                </section>
              </>
            ) : null}

            {activeView === 'products' ? (
              <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', overflow: 'hidden', background: '#111827', boxShadow: '0 18px 45px rgba(15, 23, 42, 0.16)' }}>
                <div style={{ background: '#111827', padding: '1rem 1.2rem', borderBottom: '1px solid rgba(148, 163, 184, 0.16)' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', gap: '1rem', flexWrap: 'wrap' }}>
                    <div>
                      <h2 style={{ margin: 0, color: '#f8fafc' }}>Catálogo de productos</h2>
                      <p style={{ margin: '0.2rem 0 0', color: '#94a3b8' }}>Control comercial y de inventario</p>
                    </div>
                    <span style={{ padding: '0.4rem 0.7rem', borderRadius: '999px', background: '#172b4d', color: '#a5b4fc', fontWeight: 700 }}>{products.length} productos</span>
                  </div>
                  <div style={{ display: 'grid', gap: '0.8rem', marginTop: '1rem', gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))' }}>
                    <input
                      value={productSearch}
                      onChange={(event) => setProductSearch(event.target.value)}
                      placeholder="Buscar por nombre, SKU o categoría"
                      style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                    />
                    <select
                      value={productCategoryFilter}
                      onChange={(event) => setProductCategoryFilter(event.target.value)}
                      style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                    >
                      <option value="Todos">Todos</option>
                      {productCategories.map((category) => (
                        <option key={category} value={category}>{category}</option>
                      ))}
                    </select>
                  </div>
                </div>
                <div style={{ overflowX: 'auto' }}>
                  <table style={{ width: '100%', borderCollapse: 'collapse' }}>
                    <thead style={{ background: '#0f172a' }}>
                      <tr>
                        <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Producto</th>
                        <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>SKU</th>
                        <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Precio</th>
                        <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Acción</th>
                      </tr>
                    </thead>
                    <tbody>
                      {filteredProducts.map((product) => (
                        editingProductId === product.id ? (
                          <tr key={product.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                            <td colSpan="4" style={{ padding: '0.85rem 1rem' }}>
                              <div style={{ display: 'grid', gap: '0.6rem', gridTemplateColumns: 'repeat(auto-fit, minmax(140px, 1fr))' }}>
                                <input value={productEditForm.name} onChange={(event) => setProductEditForm({ ...productEditForm, name: event.target.value })} placeholder="Nombre" style={{ padding: '0.7rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }} />
                                <input value={productEditForm.sku} onChange={(event) => setProductEditForm({ ...productEditForm, sku: event.target.value })} placeholder="SKU" style={{ padding: '0.7rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }} />
                                <input type="number" min="0" value={productEditForm.price} onChange={(event) => setProductEditForm({ ...productEditForm, price: event.target.value })} placeholder="Precio" style={{ padding: '0.7rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }} />
                                <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'center' }}>
                                  <button onClick={() => handleSaveProductEdit(product.id)} style={{ border: 'none', borderRadius: '8px', padding: '0.6rem 0.8rem', background: '#2563eb', color: 'white', fontWeight: 700, cursor: 'pointer' }}>Guardar</button>
                                  <button onClick={handleCancelProductEdit} style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '8px', padding: '0.6rem 0.8rem', background: '#0f172a', color: '#e2e8f0', cursor: 'pointer' }}>Cancelar</button>
                                </div>
                              </div>
                            </td>
                          </tr>
                        ) : (
                          <tr key={product.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                            <td style={{ padding: '0.85rem 1rem', fontWeight: 600 }}>{product.name}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{product.sku}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>${product.price.toLocaleString('es-CL')}</td>
                            <td style={{ padding: '0.85rem 1rem' }}>
                              <button disabled={!isAdmin} onClick={() => handleStartProductEdit(product)} style={{ border: 'none', borderRadius: '8px', padding: '0.55rem 0.75rem', background: isAdmin ? '#7c3aed' : '#94a3b8', color: 'white', cursor: isAdmin ? 'pointer' : 'not-allowed', fontWeight: 600 }}>Editar</button>
                            </td>
                          </tr>
                        )
                      ))}
                    </tbody>
                  </table>
                </div>
              </section>
            ) : null}

            {activeView === 'quotations' ? (
              <>
                <form onSubmit={handleCreateQuotation} style={{ display: 'grid', gap: '0.8rem', border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '14px', padding: '1rem', background: '#111827', marginBottom: '1rem' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <h2 style={{ margin: 0, color: '#f8fafc' }}>Crear cotización</h2>
                    {!isAdmin && <span style={{ color: '#7c3aed', fontWeight: 700 }}>Solo administradores</span>}
                  </div>
                  <select required aria-label="Cliente de la cotización" disabled={!isAdmin || savingQuotation} value={quotationForm.customerId} onChange={event => setQuotationForm({ ...quotationForm, customerId: event.target.value, customerName: '' })} style={{ padding: '0.8rem', borderRadius: '10px', background: '#0f172a', color: '#e2e8f0' }}>
                    <option value="">Selecciona cliente registrado</option>
                    {customers.filter(customer => customer.active !== false).map(customer => <option key={customer.id} value={customer.id}>{customer.name} ({customer.rut})</option>)}
                    <option value="prospect">Prospecto / sin registrar</option>
                  </select>
                  {quotationForm.customerId === 'prospect' && <input required maxLength={255} disabled={!isAdmin || savingQuotation} value={quotationForm.customerName} onChange={event => setQuotationForm({ ...quotationForm, customerName: event.target.value })} placeholder="Cliente" style={{ padding: '0.8rem', borderRadius: '10px', background: '#0f172a', color: '#e2e8f0' }} />}
                  <select required aria-label="Producto de la cotización" disabled={!isAdmin || savingQuotation} value={quotationForm.productId} onChange={(event) => setQuotationForm({ ...quotationForm, productId: event.target.value })} style={{ padding: '0.8rem', borderRadius: '10px', background: '#0f172a', color: '#e2e8f0' }}>
                    <option value="">Selecciona un producto</option>
                    {products.map(product => <option key={product.id} value={product.id}>{product.name} ({product.sku})</option>)}
                  </select>
                  <input required disabled={!isAdmin || savingQuotation} type="number" min="1" step="1" max="2147483647" value={quotationForm.quantity} onChange={(event) => setQuotationForm({ ...quotationForm, quantity: event.target.value })} placeholder="Cantidad" style={{ padding: '0.8rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: !isAdmin ? '#1f2937' : '#0f172a', color: '#e2e8f0' }} />
                  <button disabled={!isAdmin || savingQuotation || convertingQuotation !== null} type="submit" style={{ border: 'none', borderRadius: '10px', padding: '0.8rem 1rem', background: isAdmin ? '#2563eb' : '#94a3b8', color: 'white', fontWeight: 700, cursor: isAdmin ? 'pointer' : 'not-allowed' }}>Guardar cotización</button>
                </form>

                <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', overflow: 'hidden', background: '#111827', boxShadow: '0 18px 45px rgba(15, 23, 42, 0.16)' }}>
                  <div style={{ background: '#111827', padding: '1rem 1.2rem', borderBottom: '1px solid rgba(148, 163, 184, 0.16)', display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <div>
                      <h2 style={{ margin: 0, color: '#f8fafc' }}>Cotizaciones</h2>
                      <p style={{ margin: '0.2rem 0 0', color: '#94a3b8' }}>Precio de catálogo guardado. Convertir crea un borrador de venta sin descontar stock.</p>
                    </div>
                    <span style={{ padding: '0.4rem 0.7rem', borderRadius: '999px', background: '#172b4d', color: '#a5b4fc', fontWeight: 700 }}>{quotations.length} cotizaciones</span>
                  </div>
                  <div style={{ overflowX: 'auto' }}>
                    <table style={{ width: '100%', borderCollapse: 'collapse' }}>
                      <thead style={{ background: '#0f172a' }}>
                        <tr>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>#</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Cliente</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Producto</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Cantidad</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Total</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1' }}>Conversión</th>
                        </tr>
                      </thead>
                      <tbody>
                        {quotations.map((quotation) => (
                          <tr key={quotation.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                            <td style={{ padding: '0.85rem 1rem', fontWeight: 600 }}>#{quotation.id}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{quotation.customerName}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{quotation.productName}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{quotation.quantity}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{quotation.total == null ? "Sin total" : "$" + quotation.total.toLocaleString("es-CL", { maximumFractionDigits: 4 })}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#cbd5e1' }}>
                              {quotation.saleId != null ? 'Orden #' + quotation.saleId
                                : quotation.convertible ? (isAdmin ? <button type="button" disabled={savingQuotation || convertingQuotation !== null} onClick={() => handleConvertQuotation(quotation)}>
                                    {convertingQuotation === quotation.id ? 'Convirtiendo…' : 'Convertir a venta (borrador)'}
                                  </button> : 'Pendiente de conversión')
                                : 'Histórica sin trazabilidad'}
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </section>
              </>
            ) : null}

            {activeView === 'sales' ? (
              <>
                <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', overflow: 'hidden', background: '#111827', boxShadow: '0 18px 45px rgba(15, 23, 42, 0.16)', marginBottom: '1rem' }}>
                  <div style={{ background: '#111827', padding: '1rem 1.2rem', borderBottom: '1px solid rgba(148, 163, 184, 0.16)' }}>
                    <div style={{ display: 'flex', justifyContent: 'space-between', gap: '1rem', flexWrap: 'wrap' }}>
                      <div>
                        <h2 style={{ margin: 0, color: '#f8fafc' }}>Ventas</h2>
                        <p style={{ margin: '0.2rem 0 0', color: '#94a3b8' }}>Órdenes de venta y estados de entrega</p>
                      </div>
                      <span style={{ padding: '0.4rem 0.7rem', borderRadius: '999px', background: '#172b4d', color: '#a5b4fc', fontWeight: 700 }}>{filteredOrders.length} órdenes</span>
                    </div>
                    <div style={{ display: 'grid', gap: '0.8rem', marginTop: '1rem', gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))' }}>
                      <input
                        value={salesSearch}
                        onChange={(event) => setSalesSearch(event.target.value)}
                        placeholder="Buscar por cliente, pedido o producto"
                        style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                      />
                      <select
                        value={salesStatusFilter}
                        onChange={(event) => setSalesStatusFilter(event.target.value)}
                        style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                      >
                        <option value="Todos">Todos</option>
                        <option value="Borrador">Borrador</option>
                        <option value="Confirmada">Confirmada</option>
                        <option value="Despachada">Despachada</option>
                        <option value="Entregada">Entregada</option>
                        <option value="Anulada">Anulada</option>
                      </select>
                    </div>
                  </div>
                  <div style={{ padding: '1rem 1.2rem' }}>
                    <div style={{ display: 'flex', justifyContent: 'space-between', gap: '0.75rem', flexWrap: 'wrap', alignItems: 'center' }}>
                      {isAdmin && <button
                        type="button"
                        onClick={() => setShowOrderForm((visible) => !visible)}
                        style={{ border: 'none', borderRadius: '12px', padding: '0.9rem 1rem', background: '#10b981', color: 'white', fontWeight: 700, cursor: 'pointer' }}
                      >
                        {showOrderForm ? 'Ocultar formulario' : 'Crear nueva orden'}
                      </button>}
                      <span style={{ color: '#475569' }}>Usa el filtro para encontrar pedidos más rápido.</span>
                    </div>
                    {isAdmin && showOrderForm && (
                      <form onSubmit={handleCreateOrder} style={{ marginTop: '1rem', display: 'grid', gap: '0.8rem', border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '14px', padding: '1rem', background: '#111827' }}>
                        <div style={{ display: 'grid', gap: '0.8rem', gridTemplateColumns: '1fr 1fr' }}>
                          <select required aria-label="Cliente de la orden" value={orderForm.customerId} onChange={event => setOrderForm({ ...orderForm, customerId: event.target.value, customerName: '' })} style={{ padding: '0.85rem', borderRadius: '12px', background: '#0f172a', color: '#e2e8f0' }}>
                            <option value="">Selecciona cliente registrado</option>
                            {customers.filter(customer => customer.active !== false).map(customer => <option key={customer.id} value={customer.id}>{customer.name} ({customer.rut})</option>)}
                            <option value="prospect">Prospecto / sin registrar</option>
                          </select>
                          {orderForm.customerId === 'prospect' && <input required maxLength={255} value={orderForm.customerName} onChange={event => setOrderForm({ ...orderForm, customerName: event.target.value })} placeholder="Cliente" style={{ padding: '0.85rem', borderRadius: '12px', background: '#0f172a', color: '#e2e8f0' }} />}
                          <select required aria-label="Producto de la orden" value={orderForm.productId} onChange={(event) => setOrderForm({ ...orderForm, productId: event.target.value })} style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}>
                            <option value="">Selecciona un producto</option>
                            {products.map((product) => <option key={product.id} value={product.id}>{product.name} ({product.sku})</option>)}
                          </select>
                        </div>
                        <div style={{ display: 'grid', gap: '0.8rem', gridTemplateColumns: '1fr 1fr' }}>
                          <input required type="number" min="1" step="1" value={orderForm.quantity} onChange={(event) => setOrderForm({ ...orderForm, quantity: event.target.value })} placeholder="Cantidad" style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }} />
                          <span style={{ color: '#cbd5e1' }}>El borrador no descuenta stock.</span>
                        </div>
                        <button type="submit" disabled={savingOrder} style={{ width: '180px', border: 'none', borderRadius: '12px', padding: '0.9rem', background: '#2563eb', color: 'white', fontWeight: 700, cursor: 'pointer' }}>Registrar orden</button>
                      </form>
                    )}
                  </div>
                </section>

                <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', overflow: 'hidden', background: '#111827', boxShadow: '0 18px 45px rgba(15, 23, 42, 0.16)' }}>
                  <div style={{ background: '#111827', padding: '1rem 1.2rem', borderBottom: '1px solid rgba(148, 163, 184, 0.16)', display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <div>
                      <h2 style={{ margin: 0, color: '#f8fafc' }}>Órdenes de venta</h2>
                      <p style={{ margin: '0.2rem 0 0', color: '#94a3b8' }}>Listado de pedidos y estado de proceso</p>
                    </div>
                    <span style={{ padding: '0.4rem 0.7rem', borderRadius: '999px', background: '#172b4d', color: '#a5b4fc', fontWeight: 700 }}>{filteredOrders.length} registros</span>
                  </div>
                  {isAdmin && saleCancellation && <aside aria-label="Registro de anulación" style={{ padding: '1rem' }}>
                    <p>Orden #{saleCancellation.order.id}. Motivo: {saleCancellation.reason}</p>
                    <p>Unidades repuestas: {saleCancellation.restoredQuantity}</p>
                    <p>Registrada: {saleCancellation.cancelledAt}</p>
                    <button type="button" onClick={() => setSaleCancellation(null)}>Cerrar registro</button>
                  </aside>}
                  <div style={{ overflowX: 'auto' }}>
                    <table style={{ width: '100%', borderCollapse: 'collapse' }}>
                      <thead style={{ background: '#0f172a' }}>
                        <tr>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}># Orden</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Cliente</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Producto</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Cantidad</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Total</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Estado</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Confirmación</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Factura interna</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Anulación</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1' }}>Cotización origen</th>
                        </tr>
                      </thead>
                      <tbody>
                        {filteredOrders.map((order) => {
                          const linkedInvoice = invoicesBySaleOrder.get(order.id);
                          return (
                          <tr key={order.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                            <td style={{ padding: '0.85rem 1rem', fontWeight: 600 }}>#{order.id}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{order.customer}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{order.product}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{order.quantity}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>${order.total.toLocaleString('es-CL', { maximumFractionDigits: 4 })}</td>
                            <td style={{ padding: '0.85rem 1rem' }}>
                              <span style={{ padding: '0.25rem 0.55rem', borderRadius: '999px', background: order.status === 'Entregada' ? '#dcfce7' : '#fef3c7', color: order.status === 'Entregada' ? '#166534' : '#92400e', fontWeight: 700, fontSize: '0.8rem' }}>{order.status}</span>
                            </td>
                            <td style={{ padding: '0.85rem 1rem' }}>
                              {order.status === 'Anulada' ? (order.inventoryApplied ? 'Stock repuesto' : 'Sin movimiento de stock')
                                : order.inventoryApplied ? 'Stock descontado' : order.status !== 'Borrador'
                                ? 'Orden histórica: sin descuento automático'
                                : isAdmin ? <button type="button" disabled={confirmingOrder !== null}
                                    onClick={() => handleConfirmOrder(order)}>
                                    {confirmingOrder === order.id ? 'Confirmando…' : 'Confirmar orden y descontar stock'}
                                  </button> : 'Pendiente'}
                            </td>
                            <td style={{ padding: '0.85rem 1rem' }}>
                              {linkedInvoice ? <span>{linkedInvoice.number}</span>
                                : isAdmin && order.status === 'Confirmada' && order.inventoryApplied
                                  ? invoiceSaleId === order.id
                                    ? <form onSubmit={(event) => handleIssueSaleInvoice(event, order)}>
                                        <label>
                                          Cliente registrado
                                          <select required value={saleInvoiceCustomerId} disabled={issuingSaleInvoice || order.customerId != null}
                                            onChange={(event) => setSaleInvoiceCustomerId(event.target.value)}>
                                            <option value="">Selecciona un cliente</option>
                                            {customers.filter(customer => order.customerId == null ? customer.active !== false : customer.id === order.customerId).map((customer) => <option key={customer.id} value={customer.id}>
                                              {customer.name} ({customer.rut})
                                            </option>)}
                                          </select>
                                        </label>
                                        {order.customerId == null && <p>Venta sin cliente vinculado: confirma el comprador registrado antes de emitir.</p>}
                                        {order.customerId != null && <p>Cliente vinculado a la venta. No se puede cambiar al facturar.</p>}
                                        {customers.length === 0 && <p>Registra un cliente antes de facturar.</p>}
                                        <p>Se emitirá como pendiente. No envía correos ni vuelve a descontar stock.</p>
                                        <button type="submit" disabled={issuingSaleInvoice || !saleInvoiceCustomerId}>Confirmar emisión interna</button>
                                        <button type="button" disabled={issuingSaleInvoice}
                                          onClick={() => { setInvoiceSaleId(null); setSaleInvoiceCustomerId(''); }}>Cancelar emisión</button>
                                      </form>
                                    : <button type="button" disabled={issuingSaleInvoice}
                                        onClick={() => { setInvoiceSaleId(order.id); setSaleInvoiceCustomerId(order.customerId == null ? '' : String(order.customerId)); }}>
                                        Emitir factura interna
                                      </button>
                                  : 'No emitida'}
                            </td>
                            <td style={{ padding: '0.85rem 1rem' }}>
                              {isAdmin && order.status === 'Anulada'
                                ? <button type="button" onClick={() => handleReadSaleCancellation(order.id)}>Ver registro de anulación</button>
                                : isAdmin && order.cancellationEligible && !linkedInvoice
                                  ? cancellingSaleId === order.id
                                    ? <form onSubmit={(event) => handleCancelSale(event, order)}>
                                        <label>Motivo de anulación
                                          <textarea required maxLength={255} value={saleCancelReason} disabled={savingCancellation}
                                            onChange={(event) => setSaleCancelReason(event.target.value)} />
                                        </label>
                                        <p>No incluyas datos personales. {order.inventoryApplied
                                          ? 'Se repondrá todo el stock de la orden.' : 'El borrador no mueve stock.'}</p>
                                        <button type="submit" disabled={savingCancellation || !saleCancelReason.trim()}>
                                          Confirmar anulación total
                                        </button>
                                        <button type="button" disabled={savingCancellation}
                                          onClick={() => { setCancellingSaleId(null); setSaleCancelReason(''); }}>Volver</button>
                                      </form>
                                    : <button type="button" disabled={savingCancellation}
                                        onClick={() => { setCancellingSaleId(order.id); setSaleCancelReason(''); }}>
                                        Anular venta
                                      </button>
                                  : linkedInvoice || order.invoiceReserved ? 'No disponible: facturada o reservada' : null}
                            </td>
                          <td style={{ padding: '0.85rem 1rem', color: '#cbd5e1' }}>{order.quotationId == null ? 'Directa' : 'Cotización #' + order.quotationId}</td>
                          </tr>
                          );
                        })}
                      </tbody>
                    </table>
                  </div>
                </section>
              </>
            ) : null}

            {activeView === 'invoices' ? (
              <>
                <form onSubmit={handleCreateInvoice} style={{ display: 'grid', gap: '0.8rem', border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '14px', padding: '1rem', background: '#111827', marginBottom: '1rem' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <h2 style={{ margin: 0, color: '#f8fafc' }}>Emitir factura</h2>
                    {!isAdmin && <span style={{ color: '#7c3aed', fontWeight: 700 }}>Solo administradores</span>}
                  </div>
                  <select disabled={!isAdmin} required value={invoiceForm.customerId} onChange={(event) => setInvoiceForm({ ...invoiceForm, customerId: event.target.value })} style={{ padding: '0.8rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: !isAdmin ? '#1f2937' : '#0f172a', color: '#e2e8f0' }}>
                    <option value="">Selecciona un cliente</option>
                    {customers.filter(customer => customer.active !== false).map((customer) => <option key={customer.id} value={customer.id}>{customer.name} ({customer.rut})</option>)}
                  </select>
                  <input disabled={!isAdmin} required type="text" inputMode="decimal" pattern="[0-9]+([.,][0-9]{1,4})?" value={invoiceForm.total} onChange={(event) => setInvoiceForm({ ...invoiceForm, total: event.target.value })} placeholder="Total" style={{ padding: '0.8rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: !isAdmin ? '#1f2937' : '#0f172a', color: '#e2e8f0' }} />
                  <button disabled={!isAdmin || !customers.some(customer => customer.active !== false)} type="submit" style={{ border: 'none', borderRadius: '10px', padding: '0.8rem 1rem', background: isAdmin && customers.length > 0 ? '#2563eb' : '#94a3b8', color: 'white', fontWeight: 700, cursor: isAdmin && customers.length > 0 ? 'pointer' : 'not-allowed' }}>Emitir factura</button>
                </form>

                <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', overflow: 'hidden', background: '#111827', boxShadow: '0 18px 45px rgba(15, 23, 42, 0.16)' }}>
                  <div style={{ background: '#111827', padding: '1rem 1.2rem', borderBottom: '1px solid rgba(148, 163, 184, 0.16)' }}>
                    <div style={{ display: 'flex', justifyContent: 'space-between', gap: '1rem', flexWrap: 'wrap' }}>
                      <div>
                        <h2 style={{ margin: 0, color: '#f8fafc' }}>Facturas</h2>
                        <p style={{ margin: '0.2rem 0 0', color: '#94a3b8' }}>Control de vencimientos y pagos</p>
                      </div>
                      <span style={{ padding: '0.4rem 0.7rem', borderRadius: '999px', background: '#172b4d', color: '#a5b4fc', fontWeight: 700 }}>{filteredInvoices.length} facturas</span>
                    </div>
                    <div style={{ display: 'grid', gap: '0.8rem', marginTop: '1rem', gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))' }}>
                      <input
                        value={invoiceSearch}
                        onChange={(event) => setInvoiceSearch(event.target.value)}
                        placeholder="Buscar por cliente o número"
                        style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                      />
                      <select
                        value={invoiceStatusFilter}
                        onChange={(event) => setInvoiceStatusFilter(event.target.value)}
                        style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                      >
                        <option value="Todos">Todos</option>
                        <option value="Pagada">Pagada</option>
                        <option value="Pendiente">Pendiente</option>
                        <option value="Vencida">Vencida</option>
                      </select>
                    </div>
                  </div>
                  <div style={{ overflowX: 'auto' }}>
                    <table style={{ width: '100%', borderCollapse: 'collapse' }}>
                      <thead style={{ background: '#0f172a' }}>
                        <tr>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Documento</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Cliente</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Estado</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Vencimiento</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Total</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Acción</th>
                        </tr>
                      </thead>
                      <tbody>
                        {filteredInvoices.map((invoice) => {
                          const isOverdue = invoice.collectionStatus === 'Vencida';
                          return editingInvoiceId === invoice.id ? (
                            <tr key={invoice.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                              <td colSpan="6" style={{ padding: '0.85rem 1rem' }}>
                                <div style={{ display: 'grid', gap: '0.6rem', gridTemplateColumns: 'repeat(auto-fit, minmax(140px, 1fr))' }}>
                                  <select required value={invoiceEditForm.customerId} onChange={(event) => setInvoiceEditForm({ ...invoiceEditForm, customerId: event.target.value })} style={{ padding: '0.7rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}>
                                    <option value="">Selecciona un cliente</option>
                                    {customers.filter(customer => customer.active !== false).map((customer) => <option key={customer.id} value={customer.id}>{customer.name}</option>)}
                                  </select>
                                  <input type="text" inputMode="decimal" value={invoiceEditForm.total} onChange={(event) => setInvoiceEditForm({ ...invoiceEditForm, total: event.target.value })} placeholder="Total" style={{ padding: '0.7rem', borderRadius: '10px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }} />
                                  <div style={{ display: 'flex', gap: '0.5rem', alignItems: 'center' }}>
                                    <button onClick={() => handleSaveInvoiceEdit(invoice.id)} style={{ border: 'none', borderRadius: '8px', padding: '0.6rem 0.8rem', background: '#2563eb', color: 'white', fontWeight: 700, cursor: 'pointer' }}>Guardar</button>
                                    <button onClick={handleCancelInvoiceEdit} style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '8px', padding: '0.6rem 0.8rem', background: '#0f172a', color: '#e2e8f0', cursor: 'pointer' }}>Cancelar</button>
                                  </div>
                                </div>
                              </td>
                            </tr>
                          ) : (
                            <tr key={invoice.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                              <td style={{ padding: '0.85rem 1rem', fontWeight: 600 }}>{invoice.number}</td>
                              <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{invoice.customerName}</td>
                              <td style={{ padding: '0.85rem 1rem' }}>
                                <span style={{ padding: '0.25rem 0.55rem', borderRadius: '999px', background: invoice.paymentStatus === 'Pagada' ? '#dcfce7' : '#fef3c7', color: invoice.paymentStatus === 'Pagada' ? '#166534' : '#92400e', fontWeight: 700, fontSize: '0.8rem' }}>{invoice.collectionStatus || invoice.paymentStatus}</span>
                              </td>
                              <td style={{ padding: '0.85rem 1rem', color: isOverdue ? '#dc2626' : '#475569' }}>{invoice.dueDate}</td>
                              <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{formatClp(invoice.totalExact)}</td>
                              <td style={{ padding: '0.85rem 1rem' }}>
                                <div style={{ display: 'flex', gap: '0.5rem', flexWrap: 'wrap' }}>
                                  {invoice.saleOrderId == null && invoice.paymentStatus !== 'Pagada' && !invoice.paymentRegistered && <button disabled={!isAdmin} onClick={() => handleStartInvoiceEdit(invoice)} style={{ border: 'none', borderRadius: '8px', padding: '0.55rem 0.75rem', background: isAdmin ? '#0f766e' : '#94a3b8', color: 'white', cursor: isAdmin ? 'pointer' : 'not-allowed', fontWeight: 600 }}>Editar</button>}
                                  {invoice.saleOrderId != null && <span>Venta #{invoice.saleOrderId}</span>}
                                  {(invoice.paymentStatus === 'Pagada' || invoice.paymentRegistered) && <span>Datos protegidos por pago</span>}
                                  {isAdmin && (invoice.paymentStatus !== 'Pagada' || invoice.paymentRegistered) && <button onClick={() => handleUpdatePaymentStatus(invoice.id, invoice.paymentStatus === 'Pagada' ? 'Pendiente' : 'Pagada')} style={{ border: 'none', borderRadius: '8px', padding: '0.55rem 0.75rem', background: '#2563eb', color: 'white', cursor: 'pointer', fontWeight: 600 }}>
                                    {invoice.paymentStatus === 'Pagada' ? 'Marcar pendiente' : 'Marcar pagada'}
                                  </button>}
                                  {renderPdfButton('factura', invoice.id)}
                                  {isAdmin && <DocumentMailButton canSend={documentMailAvailable} fetchWithAuth={fetchWithAuth} kind="factura" id={invoice.id} />}
                                </div>
                              </td>
                            </tr>
                          );
                        })}
                      </tbody>
                    </table>
                  </div>
                </section>
              </>
            ) : null}

            {activeView === 'collections' ? (
              <>
                <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', overflow: 'hidden', background: '#111827', boxShadow: '0 18px 45px rgba(15, 23, 42, 0.16)', marginBottom: '1rem' }}>
                  <div style={{ background: '#111827', padding: '1rem 1.2rem', borderBottom: '1px solid rgba(148, 163, 184, 0.16)' }}>
                    <div style={{ display: 'flex', justifyContent: 'space-between', gap: '1rem', flexWrap: 'wrap' }}>
                      <div>
                        <h2 style={{ margin: 0, color: '#f8fafc' }}>Cobranzas</h2>
                        <p style={{ margin: '0.2rem 0 0', color: '#94a3b8' }}>Seguimiento de facturas impagas y acciones de cobro</p>
                      </div>
                      <span style={{ padding: '0.4rem 0.7rem', borderRadius: '999px', background: '#2c151f', color: '#fda4af', fontWeight: 700 }}>{filteredCollections.length} pendientes</span>
                    </div>
                    <div style={{ display: 'grid', gap: '0.8rem', marginTop: '1rem', gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))' }}>
                      <input
                        value={collectionSearch}
                        onChange={(event) => setCollectionSearch(event.target.value)}
                        placeholder="Buscar por cliente o factura"
                        style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                      />
                      <select
                        aria-label="Estado de cobranza"
                        value={collectionStatusFilter}
                        onChange={(event) => setCollectionStatusFilter(event.target.value)}
                        style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                      >
                        <option value="Todos">Todos</option>
                        <option value="Pendiente">Pendiente</option>
                        <option value="Vencida">Vencida</option>
                        <option value="Sin vencimiento válido">Sin vencimiento válido</option>
                      </select>
                    </div>
                  </div>
                </section>

                <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', overflow: 'hidden', background: '#111827', boxShadow: '0 18px 45px rgba(15, 23, 42, 0.16)' }}>
                  <div style={{ background: '#111827', padding: '1rem 1.2rem', borderBottom: '1px solid rgba(148, 163, 184, 0.16)', display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <div>
                      <h2 style={{ margin: 0, color: '#f8fafc' }}>Gestión de cobros</h2>
                      <p style={{ margin: '0.2rem 0 0', color: '#94a3b8' }}>Facturas impagas con estado y próxima acción</p>
                    </div>
                    <span style={{ padding: '0.4rem 0.7rem', borderRadius: '999px', background: '#0f172a', color: '#a5b4fc', fontWeight: 700 }}>{filteredCollections.length} ítems</span>
                  </div>
                  <div style={{ overflowX: 'auto' }}>
                    <table style={{ width: '100%', borderCollapse: 'collapse' }}>
                      <thead style={{ background: '#0f172a' }}>
                        <tr>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Factura</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Cliente</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Estado</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Vencimiento</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Total</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Acción</th>
                        </tr>
                      </thead>
                      <tbody>
                        {filteredCollections.map((invoice) => {
                          const isOverdue = invoice.collectionStatus === 'Vencida';
                          return (
                            <tr key={invoice.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                              <td style={{ padding: '0.85rem 1rem', fontWeight: 600 }}>{invoice.number}</td>
                              <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{invoice.customerName}</td>
                              <td style={{ padding: '0.85rem 1rem' }}>
                                <span style={{ padding: '0.25rem 0.55rem', borderRadius: '999px', background: isOverdue ? '#fee2e2' : '#fef3c7', color: isOverdue ? '#b91c1c' : '#92400e', fontWeight: 700, fontSize: '0.8rem' }}>{invoice.collectionStatus || 'Sin vencimiento válido'}</span>
                              </td>
                              <td style={{ padding: '0.85rem 1rem', color: isOverdue ? '#dc2626' : '#475569' }}>{invoice.dueDate || 'Sin fecha'}</td>
                              <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{formatClp(invoice.totalExact)}</td>
                              <td style={{ padding: '0.85rem 1rem' }}>
                                {isAdmin && <button onClick={() => handleUpdatePaymentStatus(invoice.id, 'Pagada')} style={{ border: 'none', borderRadius: '8px', padding: '0.55rem 0.75rem', background: '#2563eb', color: 'white', cursor: 'pointer', fontWeight: 600 }}>Marcar pagada</button>}
                              </td>
                            </tr>
                          );
                        })}
                      </tbody>
                    </table>
                  </div>
                </section>
              </>
            ) : null}

            {activeView === 'reports' ? (
              <section style={{ background: '#111827', border: '1px solid rgba(148,163,184,.2)', padding: '1rem', borderRadius: '16px' }}>
                <h2 style={{ color: '#f8fafc' }}>Reporte comercial de ventas</h2>
                <p style={{ color: '#cbd5e1' }}>Fecha de confirmación (hora de Chile). Ventas vigentes y anuladas se muestran por separado; no equivale a facturación ni cobranza.</p>
                <form onSubmit={event => { event.preventDefault(); loadSalesReport(); }} style={{ display: 'flex', gap: '1rem', flexWrap: 'wrap', alignItems: 'end' }}>
                  <label>Desde <input aria-label="Desde" type="date" required value={reportFilter.from} onChange={e => setReportFilter({ ...reportFilter, from: e.target.value })} /></label>
                  <label>Hasta <input aria-label="Hasta" type="date" required value={reportFilter.to} onChange={e => setReportFilter({ ...reportFilter, to: e.target.value })} /></label>
                  <label>Cliente <select aria-label="Cliente del reporte" value={reportFilter.customerId} onChange={e => setReportFilter({ ...reportFilter, customerId: e.target.value })}>
                    <option value="0">Todos (incluye prospectos)</option>
                    {customers.map(c => <option key={c.id} value={c.id}>{c.name} ({c.rut})</option>)}
                  </select></label>
                  <label>Estado <select aria-label="Estado de la venta" value={reportFilter.status} onChange={e => setReportFilter({ ...reportFilter, status: e.target.value })}>
                    <option>Todos</option><option>Confirmada</option><option>Anulada</option>
                  </select></label>
                  <button type="submit" disabled={loadingSalesReport}>Consultar reporte</button>
                </form>
                {loadingSalesReport && <p>Consultando ventas registradas...</p>}
                {salesReport && (
                  <>
                    <p>Período consultado: {salesReport.from} al {salesReport.to}</p>
                    <p aria-label="Ventas confirmadas del período">Confirmadas vigentes: {salesReport.confirmedCount} · ${salesReport.confirmedTotal.toLocaleString('es-CL', { maximumFractionDigits: 4 })}</p>
                    <p>Anuladas con confirmación registrada: {salesReport.cancelledCount} · ${salesReport.cancelledTotal.toLocaleString('es-CL', { maximumFractionDigits: 4 })}</p>
                    <p>Sin fecha verificable (excluidas): {salesReport.undatedCount}</p>
                    <p>Las anulaciones se reflejan según el estado actual, no como reconstrucción de cierres históricos.</p>
                    {salesReport.rows.length > 0 ? <div style={{ overflowX: 'auto' }}><table style={{ width: '100%', textAlign: 'left' }}><thead><tr>
                      <th>Orden</th><th>Cliente</th><th>SKU</th><th>Fecha confirmación</th><th>Estado</th><th>Total</th>
                    </tr></thead><tbody>{salesReport.rows.map(row => <tr key={row.id}>
                      <td>#{row.id}</td><td>{row.customerName}{row.customerId == null ? ' (sin vincular)' : ''}</td><td>{row.sku}</td>
                      <td>{new Date(row.confirmedAt).toLocaleString('es-CL', { timeZone: 'America/Santiago' })}</td><td>{row.status}</td>
                      <td>${row.total.toLocaleString('es-CL', { maximumFractionDigits: 4 })}</td>
                    </tr>)}</tbody></table></div> : <p>No hay ventas con fecha registrada para estos filtros.</p>}
                    <p>Página {salesReport.page + 1} · {salesReport.totalRows} registros</p>
                    <button type="button" disabled={salesReport.page === 0 || loadingSalesReport} onClick={() => loadSalesReport(salesReport.page - 1, salesReport)}>Anterior</button>
                    <button type="button" disabled={(salesReport.page + 1) * salesReport.pageSize >= salesReport.totalRows || loadingSalesReport} onClick={() => loadSalesReport(salesReport.page + 1, salesReport)}>Siguiente</button>
                  </>
                )}
              </section>
            ) : null}

            {activeView === 'reports' && <InvoiceCommercialReport customers={customers}
              fetchWithAuth={fetchWithAuth} initialFilters={initialReportFilter} />}

            {activeView === 'receipts' ? (
              <>
                <form onSubmit={handleCreateReceipt} style={{ display: 'grid', gap: '0.8rem', border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '14px', padding: '1rem', background: '#111827', marginBottom: '1rem' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                    <h2 style={{ margin: 0, color: '#f8fafc' }}>Recuperar boleta de pago</h2>
                    {!isAdmin && <span style={{ color: '#7c3aed', fontWeight: 700 }}>Solo administradores</span>}
                  </div>
                  <p style={{ color: '#94a3b8', margin: 0 }}>Las boletas se generan automáticamente al registrar el pago. Si hace falta recuperarla, selecciona la factura pagada; el cliente, monto y moneda se obtienen del pago registrado.</p>
                  <select aria-label="Factura pagada para recuperar boleta" disabled={!isAdmin} required value={receiptForm.invoiceId} onChange={(event) => setReceiptForm({ invoiceId: event.target.value })} style={{ padding: '0.8rem', borderRadius: '10px', background: '#0f172a', color: '#e2e8f0' }}>
                    <option value="">Selecciona la factura pagada</option>
                    {invoices.filter(invoice => invoice.paymentStatus === 'Pagada' && invoice.paymentRegistered).map(invoice => (
                      <option key={invoice.id} value={invoice.id}>{invoice.number} · {invoice.customerName}</option>
                    ))}
                  </select>
                  <button disabled={!isAdmin || !receiptForm.invoiceId} type="submit" style={{ border: 'none', borderRadius: '10px', padding: '0.8rem 1rem', background: isAdmin && receiptForm.invoiceId ? '#0f766e' : '#94a3b8', color: 'white', fontWeight: 700 }}>Recuperar boleta</button>
                </form>

                <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', overflow: 'hidden', background: '#111827', boxShadow: '0 18px 45px rgba(15, 23, 42, 0.16)' }}>
                  <div style={{ background: '#111827', padding: '1rem 1.2rem', borderBottom: '1px solid rgba(148, 163, 184, 0.16)' }}>
                    <div style={{ display: 'flex', justifyContent: 'space-between', gap: '1rem', flexWrap: 'wrap' }}>
                      <div>
                        <h2 style={{ margin: 0, color: '#f8fafc' }}>Boletas</h2>
                        <p style={{ margin: '0.2rem 0 0', color: '#94a3b8' }}>Seguimiento de comprobantes emitidos y su estado</p>
                      </div>
                      <span style={{ padding: '0.4rem 0.7rem', borderRadius: '999px', background: '#172b4d', color: '#a5b4fc', fontWeight: 700 }}>{filteredReceipts.length} boletas</span>
                    </div>
                    <div style={{ display: 'grid', gap: '0.8rem', marginTop: '1rem', gridTemplateColumns: 'repeat(auto-fit, minmax(240px, 1fr))' }}>
                      <input
                        value={receiptSearch}
                        onChange={(event) => setReceiptSearch(event.target.value)}
                        placeholder="Buscar boleta por ID, factura o cliente"
                        style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                      />
                      <div style={{ display: 'flex', alignItems: 'center' }}>
                        <span style={{ color: '#475569' }}>Filtra los comprobantes en tiempo real.</span>
                      </div>
                    </div>
                  </div>
                  <div style={{ overflowX: 'auto' }}>
                    <table style={{ width: '100%', borderCollapse: 'collapse' }}>
                      <thead style={{ background: '#0f172a' }}>
                        <tr>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>ID</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Factura</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Cliente</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Monto</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Estado</th>
                          <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#334155', fontSize: '0.85rem' }}>Acción</th>
                        </tr>
                      </thead>
                      <tbody>
                        {filteredReceipts.map((receipt) => (
                          <tr key={receipt.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                            <td style={{ padding: '0.85rem 1rem', fontWeight: 600 }}>{receipt.id}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{receipt.invoiceId}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{receipt.customerId}</td>
                            <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{formatDecimal(receipt.amountExact) ?? 'No disponible'} {receipt.currency}</td>
                            <td style={{ padding: '0.85rem 1rem' }}>
                              <span style={{ padding: '0.25rem 0.55rem', borderRadius: '999px', background: receipt.status === 'VALIDATED' ? '#dcfce7' : '#fef3c7', color: receipt.status === 'VALIDATED' ? '#166534' : '#92400e', fontWeight: 700, fontSize: '0.8rem' }}>{receipt.status}</span>
                            </td>
                            <td style={{ padding: '0.85rem 1rem' }}>
                              <div style={{ display: 'flex', gap: '0.5rem', flexWrap: 'wrap' }}>
                                {renderPdfButton('boleta', receipt.id)}
                                {isAdmin && <DocumentMailButton canSend={documentMailAvailable} fetchWithAuth={fetchWithAuth} kind="boleta" id={receipt.id} />}
                              </div>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </section>
              </>
            ) : null}

            {activeView === 'inventory' ? (
              <section style={{ border: '1px solid rgba(148, 163, 184, 0.16)', borderRadius: '16px', overflow: 'hidden', background: '#111827', boxShadow: '0 18px 45px rgba(15, 23, 42, 0.16)' }}>
                <div style={{ background: '#111827', padding: '1rem 1.2rem', borderBottom: '1px solid rgba(148, 163, 184, 0.16)' }}>
                  <div style={{ display: 'flex', justifyContent: 'space-between', gap: '1rem', flexWrap: 'wrap' }}>
                    <div>
                      <h2 style={{ margin: 0, color: '#f8fafc' }}>Inventario</h2>
                      <p style={{ margin: '0.2rem 0 0', color: '#94a3b8' }}>Control de stock y movimientos</p>
                    </div>
                    <span style={{ padding: '0.4rem 0.7rem', borderRadius: '999px', background: '#172b4d', color: '#a5b4fc', fontWeight: 700 }}>{filteredInventory.length} ítems</span>
                  </div>
                  <div style={{ display: 'grid', gap: '1rem', marginTop: '1rem', gridTemplateColumns: '1fr minmax(260px, 1fr)' }}>
                    <div style={{ display: 'grid', gap: '0.8rem' }}>
                      <input
                        value={inventorySearch}
                        onChange={(event) => setInventorySearch(event.target.value)}
                        placeholder="Buscar por producto o SKU"
                        style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                      />
                      {isAdmin && (
                        <>
                          <input
                            value={inventoryMovement.sku}
                            disabled={savingInventoryMovement}
                            maxLength={255}
                            onChange={(event) => setInventoryMovement({ ...inventoryMovement, sku: event.target.value })}
                            placeholder="SKU exacto"
                            style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                          />
                          <div style={{ display: 'grid', gap: '0.8rem', gridTemplateColumns: '1fr 1fr' }}>
                            <select
                              aria-label="Tipo de movimiento"
                              value={inventoryMovement.type}
                              disabled={savingInventoryMovement}
                              onChange={(event) => setInventoryMovement({ ...inventoryMovement, type: event.target.value })}
                              style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                            >
                              <option value="IN">Ingreso</option>
                              <option value="OUT">Salida</option>
                            </select>
                            <input
                              type="number"
                              min="1"
                              step="1"
                              max="2147483647"
                              value={inventoryMovement.quantity}
                              disabled={savingInventoryMovement}
                              onChange={(event) => setInventoryMovement({ ...inventoryMovement, quantity: event.target.value })}
                              placeholder="Cantidad"
                              style={{ width: '100%', padding: '0.85rem', borderRadius: '12px', border: '1px solid rgba(148, 163, 184, 0.16)', background: '#0f172a', color: '#e2e8f0' }}
                            />
                          </div>
                          <p style={{ margin: 0, color: '#94a3b8' }}>Se actualiza el saldo. El historial de movimientos aún no está disponible.</p>
                          <button
                            type="button"
                            disabled={savingInventoryMovement}
                            onClick={handleInventoryMovement}
                            style={{ width: '100%', padding: '0.9rem', borderRadius: '12px', border: 'none', background: savingInventoryMovement ? '#64748b' : '#2563eb', color: 'white', fontWeight: 700, cursor: savingInventoryMovement ? 'wait' : 'pointer' }}
                          >
                            {savingInventoryMovement ? 'Registrando…' : 'Registrar movimiento'}
                          </button>
                        </>
                      )}
                    </div>
                  </div>
                </div>
                <div style={{ overflowX: 'auto' }}>
                  <table style={{ width: '100%', borderCollapse: 'collapse' }}>
                    <thead style={{ background: '#0f172a' }}>
                      <tr>
                        <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Producto</th>
                        <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>SKU</th>
                        <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Stock</th>
                        <th style={{ textAlign: 'left', padding: '0.85rem 1rem', color: '#cbd5e1', fontSize: '0.85rem' }}>Precio</th>
                      </tr>
                    </thead>
                    <tbody>
                      {filteredInventory.map((item) => (
                        <tr key={item.id} style={{ borderTop: '1px solid rgba(148, 163, 184, 0.12)' }}>
                          <td style={{ padding: '0.85rem 1rem', fontWeight: 600 }}>{item.name}</td>
                          <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{item.sku}</td>
                          <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>{item.stock}</td>
                          <td style={{ padding: '0.85rem 1rem', color: '#475569' }}>${item.price.toLocaleString('es-CL')}</td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              </section>
            ) : null}
          </main>
        </div>
      )}
    </div>
  );
}

export default App;
