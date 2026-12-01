package cn.edu.ecnu.oomall.product.domain;

/** 已受理的库存扣减或归还操作。 */
public class StockOperation {
    private Long id;
    private String operationId;
    private String orderSn;
    private StockOperationType operationType;
    private String sourceOperationId;
    private String items;

    public StockOperation() {
    }

    public StockOperation(String operationId, String orderSn,
                          StockOperationType operationType, String sourceOperationId, String items) {
        this.operationId = operationId;
        this.orderSn = orderSn;
        this.operationType = operationType;
        this.sourceOperationId = sourceOperationId;
        this.items = items;
    }

    public Long getId() {
        return id;
    }

    public void setId(Long id) {
        this.id = id;
    }

    public String getOperationId() {
        return operationId;
    }

    public void setOperationId(String operationId) {
        this.operationId = operationId;
    }

    public String getOrderSn() {
        return orderSn;
    }

    public void setOrderSn(String orderSn) {
        this.orderSn = orderSn;
    }

    public StockOperationType getOperationType() {
        return operationType;
    }

    public void setOperationType(StockOperationType operationType) {
        this.operationType = operationType;
    }

    public String getSourceOperationId() {
        return sourceOperationId;
    }

    public void setSourceOperationId(String sourceOperationId) {
        this.sourceOperationId = sourceOperationId;
    }

    public String getItems() {
        return items;
    }

    public void setItems(String items) {
        this.items = items;
    }
}
