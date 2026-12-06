# 注册登陆模块
## 背景
注册登陆是很常见的业务需求，本文介绍实现该逻辑的普遍方法与流程。

## 注册模块
注册部分比较简单，要解决的问题是如何把用户的信息存下来。方法就是把用户提交的信息校验后写入数据库中。在实现上我们先对用户的输入进行预处理，然后查下数据库中是否已经有该用户，如果有的话就报错。
这里需要注意的是密码的处理，数据库中不应该存储明文的密码，而是要对它进行哈希运算，将哈希值写入数据库。之后登陆时也是哈希运算后比较两个值是否相等。这是从敏感数据的安全性考虑，避免数据库被攻击造成的密码泄露。

```Java
public Customer register(String mobile, String password, String name) {
    mobile = mobile.trim();
    if (customers.existsByMobile(mobile)) {
        throw new BusinessException("MOBILE_EXISTS", HttpStatus.CONFLICT, "mobile already registered");
    }
    System.out.println("Registering customer with mobile: " + mobile + ", name: " + name);
    String encodedPassword = encoder.encode(password);
    String trimmedName = name.trim();
    Customer customer = new Customer(mobile, encodedPassword, trimmedName);
    customers.insert(customer);
    return customer;
}
```

## 登陆模块
登陆模块的基础功能是要校验用户的登陆信息是否正确，也就是查找数据库中是否有用户的信息。
但除此之外，登陆模块还需要实现的逻辑是用户Token的返回。如果没有这部分逻辑，那么之后用户的每次请求都需要包含完整的登陆信息，每次又需要服务器去查找校验一遍，对性能的影响非常大。
那么我们就需要给登陆成功的用户一个身份，类型是Token，数值上可以看作是一串字符串。那么之后用户只需要在每次请求上附加这个字符串，我们的服务端就能知道用户是谁，避免重复的校验。
另外，在服务端上，为了性能的高效。我们可以把用户信息与Token的对应关系存在Redis缓存中，避免每次访问都需要去读取磁盘上的数据库。实现上就像代码中`values.set(sessionKey, sessionValue, ttl);`这样。
```Java
public Session login(String mobile, String password) {
    String trimmedMobile = mobile.trim();
    String trimmedMobile = mobile.trim();
    Optional<Customer> optionalCustomer = customers.findByMobile(trimmedMobile);
    if (optionalCustomer.isEmpty()) {
        throw invalidCredential();
    }
    Customer customer = optionalCustomer.get();
    if (!"NORMAL".equals(customer.getStatus())) {
        throw new BusinessException("CUSTOMER_DISABLED", HttpStatus.FORBIDDEN, "customer disabled");
    }
    if (!encoder.matches(password, customer.getPassword())) {
        throw invalidCredential();
    }
    UUID uuid = UUID.randomUUID();
    String id = uuid.toString().replace("-", "");
    try {
        String sessionKey = key(id);
        String sessionValue = customer.getId() + ":" + Role.CUSTOMER.name();
        ValueOperations<String, String> values = redis.opsForValue();
        values.set(sessionKey, sessionValue, ttl); // such as: SET session:1234 "1001:WANG" EX 1800
    } catch (Exception exception) {
        throw unavailable();
    }
    Instant expiresAt = Instant.now().plus(ttl);
    Session session = new Session(id, expiresAt);
}
```