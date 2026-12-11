package com.flashorder.order;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.time.Instant;
import java.util.List;

@Mapper
interface OrderMapper {
    @Insert("""
            INSERT INTO purchase_orders (order_id, sku, quantity, status, next_check_at)
            VALUES (#{orderId}, #{sku}, #{quantity}, 'PENDING_RESERVATION',
                    TIMESTAMPADD(SECOND, 5, UTC_TIMESTAMP(6)))
            ON DUPLICATE KEY UPDATE order_id = order_id
            """)
    void putOrder(String orderId, String sku, int quantity);

    @Select("""
            SELECT order_id, sku, quantity, status, expires_at
            FROM purchase_orders WHERE order_id = #{orderId}
            """)
    PurchaseOrder find(String orderId);

    @Update("""
            UPDATE purchase_orders SET status = #{next}, expires_at = #{expiresAt},
                next_check_at = CASE WHEN #{next} = 'RESERVED' THEN #{expiresAt} ELSE NULL END
            WHERE order_id = #{orderId} AND status = #{expected}
            """)
    void recordResult(String orderId, PurchaseOrder.Status expected, PurchaseOrder.Status next, Instant expiresAt);

    @Update("""
            UPDATE purchase_orders SET status = #{intent},
                next_check_at = TIMESTAMPADD(SECOND, 5, UTC_TIMESTAMP(6))
            WHERE order_id = #{orderId} AND status = 'RESERVED'
            """)
    void beginSettlement(String orderId, PurchaseOrder.Status intent);

    @Select("""
            SELECT order_id FROM purchase_orders
            WHERE next_check_at <= UTC_TIMESTAMP(6)
            ORDER BY next_check_at, order_id LIMIT 100
            """)
    List<String> dueOrders();

    @Update("""
            UPDATE purchase_orders SET next_check_at = TIMESTAMPADD(SECOND, 5, UTC_TIMESTAMP(6))
            WHERE order_id = #{orderId} AND next_check_at <= UTC_TIMESTAMP(6)
            """)
    int deferNextCheck(String orderId);
}
