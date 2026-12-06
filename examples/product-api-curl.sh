# Product 服务使用 Shop 服务创建的商户和平台管理员 Session。
# Product 会通过 ShopClient 查询当前商户的店铺，不需要传 shopId。

# 1. 商户创建商品。将 YOUR_MERCHANT_SESSION_ID 替换为实际值。
# 成功后记下响应 data.id；下方以商品 ID 1 为例。
curl -i -X POST 'http://127.0.0.1:8083/api/products' \
  -H 'Content-Type: application/json' \
  -H 'X-Session-Id: YOUR_MERCHANT_SESSION_ID' \
  -d '{
    "name": "Java 编程入门",
    "description": "Spring Boot 入门教材",
    "price": 5900,
    "stock": 100
  }'

# 2. 商户分页查看自己的商品。
curl -i -G 'http://127.0.0.1:8083/api/merchant/products' \
  -H 'X-Session-Id: YOUR_MERCHANT_SESSION_ID' \
  --data-urlencode 'page=0' \
  --data-urlencode 'pageSize=10'

# 3. 商户查看自己的单个商品。商品必须属于当前商户。
curl -i 'http://127.0.0.1:8083/api/merchant/products/1' \
  -H 'X-Session-Id: YOUR_MERCHANT_SESSION_ID'

# 4. 商户修改 DRAFT 或 REJECTED 商品。修改后状态会重新变为 DRAFT。
curl -i -X PUT 'http://127.0.0.1:8083/api/merchant/products/1' \
  -H 'Content-Type: application/json' \
  -H 'X-Session-Id: YOUR_MERCHANT_SESSION_ID' \
  -d '{
    "name": "Java 编程入门（第二版）",
    "description": "Spring Boot 入门教材，已更新示例",
    "price": 6900,
    "stock": 120
  }'

# 5. 平台管理员查看待审核商品。
curl -i -G 'http://127.0.0.1:8083/api/product-review-queue' \
  -H 'X-Session-Id: YOUR_PLATFORM_ADMIN_SESSION_ID' \
  --data-urlencode 'status=DRAFT' \
  --data-urlencode 'page=0' \
  --data-urlencode 'pageSize=10'

# 6. 平台管理员批准商品。批准后商品状态为 OFFLINE。
curl -i -X PUT 'http://127.0.0.1:8083/api/products/1/review' \
  -H 'Content-Type: application/json' \
  -H 'X-Session-Id: YOUR_PLATFORM_ADMIN_SESSION_ID' \
  -d '{
    "approved": true
  }'

# 7. 平台管理员拒绝商品。请对另一个处于 DRAFT 状态的商品执行，例如商品 ID 2。
curl -i -X PUT 'http://127.0.0.1:8083/api/products/2/review' \
  -H 'Content-Type: application/json' \
  -H 'X-Session-Id: YOUR_PLATFORM_ADMIN_SESSION_ID' \
  -d '{
    "approved": false,
    "reason": "商品描述不完整"
  }'

# 8. 商户上线已经批准的商品。
curl -i -X PUT 'http://127.0.0.1:8083/api/merchant/products/1/online' \
  -H 'X-Session-Id: YOUR_MERCHANT_SESSION_ID'

# 9. 顾客匿名浏览已经上线的商品。
curl -i -G 'http://127.0.0.1:8083/api/products' \
  --data-urlencode 'name=Java 编程入门（第二版）' \
  --data-urlencode 'page=0' \
  --data-urlencode 'pageSize=10'

# 10. 顾客匿名查看已经上线的单个商品详情。
curl -i 'http://127.0.0.1:8083/api/products/1'

# 11. 商户下线自己的 ONLINE 商品。
curl -i -X PUT 'http://127.0.0.1:8083/api/merchant/products/1/offline' \
  -H 'X-Session-Id: YOUR_MERCHANT_SESSION_ID'

# 12. 平台管理员强制下线 ONLINE 商品。
# 该操作与第 11 步二选一；请在商品仍为 ONLINE 时执行。
curl -i -X PUT 'http://127.0.0.1:8083/api/products/1/offline' \
  -H 'X-Session-Id: YOUR_PLATFORM_ADMIN_SESSION_ID'
