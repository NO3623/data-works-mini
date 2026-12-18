CREATE TABLE input_orders (
  order_id STRING,
  user_id STRING,
  amount DECIMAL(12,2),
  order_date STRING
)
ROW FORMAT DELIMITED
FIELDS TERMINATED BY ',';
