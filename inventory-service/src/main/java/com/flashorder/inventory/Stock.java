package com.flashorder.inventory;

public record Stock(String sku, int total, int available, int reserved, int sold) {
}
