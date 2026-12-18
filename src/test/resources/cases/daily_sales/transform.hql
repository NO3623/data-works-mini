CREATE TABLE actual_result AS
SELECT user_id, SUM(amount) AS total_amount
FROM input_orders
GROUP BY user_id;
