package com.flashorder.inventory;

import org.apache.ibatis.annotations.Insert;
import org.apache.ibatis.annotations.Mapper;
import org.apache.ibatis.annotations.Select;
import org.apache.ibatis.annotations.Update;

import java.util.List;

@Mapper
interface InventoryMapper {
    @Insert("""
            INSERT INTO reservations (order_id, sku, quantity, status)
            VALUES (#{orderId}, #{sku}, #{quantity}, 'PENDING')
            ON DUPLICATE KEY UPDATE order_id = order_id
            """)
    void putReservation(String orderId, String sku, int quantity);

    @Select("""
            SELECT order_id, sku, quantity, status, expires_at
            FROM reservations WHERE order_id = #{orderId} FOR UPDATE
            """)
    Reservation lockReservation(String orderId);

    @Update("""
            UPDATE stock
            SET available = available - #{quantity}, reserved = reserved + #{quantity}
            WHERE sku = #{sku} AND available >= #{quantity}
            """)
    int reserveStock(String sku, int quantity);

    @Update("""
            UPDATE reservations SET status = 'RESERVED',
                expires_at = TIMESTAMPADD(SECOND, #{holdSeconds}, UTC_TIMESTAMP(6))
            WHERE order_id = #{orderId}
            """)
    void markReserved(String orderId, int holdSeconds);

    @Update("UPDATE reservations SET status = #{status} WHERE order_id = #{orderId}")
    void markRejected(String orderId, Reservation.Status status);

    @Select("SELECT sku, total, available, reserved, sold FROM stock WHERE sku = #{sku}")
    Stock findStock(String sku);

    @Update("""
            UPDATE reservations
            SET status = CASE WHEN expires_at <= UTC_TIMESTAMP(6) THEN 'EXPIRED' ELSE #{requested} END
            WHERE order_id = #{orderId} AND status = 'RESERVED'
              AND (#{requested} <> 'EXPIRED' OR expires_at <= UTC_TIMESTAMP(6))
            """)
    int settleReservation(String orderId, Reservation.Status requested);

    @Update("""
            UPDATE stock SET reserved = reserved - #{quantity},
                available = available + CASE WHEN #{confirmed} THEN 0 ELSE #{quantity} END,
                sold = sold + CASE WHEN #{confirmed} THEN #{quantity} ELSE 0 END
            WHERE sku = #{sku} AND reserved >= #{quantity}
            """)
    int settleStock(String sku, int quantity, boolean confirmed);

    @Select("""
            SELECT order_id FROM reservations
            WHERE status = 'RESERVED' AND expires_at <= UTC_TIMESTAMP(6)
            ORDER BY expires_at, order_id LIMIT 100
            """)
    List<String> expiredOrders();
}
