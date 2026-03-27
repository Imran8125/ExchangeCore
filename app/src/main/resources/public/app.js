// Connect to Javalin backend WebSocket
const ws = new WebSocket(`ws://${window.location.host}/api/ws`);

// State
let bids = new Map(); // price -> quantity
let asks = new Map(); // price -> quantity
let tradesCount = 0;
let startTime = Date.now();

// Elements
const asksContainer = document.getElementById('asks');
const bidsContainer = document.getElementById('bids');
const spreadValue = document.getElementById('spread-value');
const tradesList = document.getElementById('trades-list');
const tThroughput = document.getElementById('t-throughput');

ws.onmessage = (event) => {
    const data = JSON.parse(event.data);
    
    if (data.eventType === 'ORDER') {
        handleOrderEvent(data);
    } else if (data.eventType === 'TRADE') {
        handleTradeEvent(data);
        tradesCount++;
    }
    
    renderOrderBook();
};

function handleOrderEvent(data) {
    // Simplify logic to just track resting qty at price levels based on LIMIT orders
    // In a real system, we subtract qty on matches or cancels. 
    // Here we just accumulate or overwrite for a simplified visual effect.
    if (data.type === 'LIMIT') {
        const book = data.side === 'BUY' ? bids : asks;
        const currentQty = book.get(data.price) || 0;
        book.set(data.price, currentQty + data.qty);
    } else if (data.type === 'CANCEL') {
        // Ideally we'd remove from book, but in this mock without 
        // full synchronization we'll randomly decrease a level or ignore
    }
}

function handleTradeEvent(data) {
    const row = document.createElement('div');
    row.className = `trade-row ${data.side || (Math.random() > 0.5 ? 'BUY' : 'SELL')}`; // Use random side if not provided natively
    
    const timeStr = new Date().toLocaleTimeString('en-US', {hour12: false, fractionalSecondDigits: 3});
    
    row.innerHTML = `
        <span>${timeStr}</span>
        <span>$${data.price.toFixed(2)}</span>
        <span>${data.qty}</span>
    `;
    
    tradesList.prepend(row);
    if (tradesList.children.length > 50) {
        tradesList.removeChild(tradesList.lastChild);
    }
}

function renderOrderBook() {
    // Sort asks descending, bids descending
    let sortedAsks = Array.from(asks.entries()).sort((a, b) => b[0] - a[0]); // highest on top
    let sortedBids = Array.from(bids.entries()).sort((a, b) => b[0] - a[0]); // highest on top
    
    // We only want top 12 levels to fit on screen
    const displayAsks = sortedAsks.slice(-12); // lowest asks (closest to spread) at the bottom
    const displayBids = sortedBids.slice(0, 12); // highest bids at top
    
    let maxAggAsks = 0;
    let aggAsk = 0;
    const askRows = displayAsks.map(a => {
        aggAsk += a[1];
        maxAggAsks = Math.max(maxAggAsks, aggAsk);
        return {price: a[0], qty: a[1], total: aggAsk};
    });

    let maxAggBids = 0;
    let aggBid = 0;
    const bidRows = displayBids.map(b => {
        aggBid += b[1];
        maxAggBids = Math.max(maxAggBids, aggBid);
        return {price: b[0], qty: b[1], total: aggBid};
    });
    
    const maxTotal = Math.max(maxAggAsks, maxAggBids);

    asksContainer.innerHTML = askRows.map(r => `
        <div class="book-row ask" style="--width: ${(r.total/maxTotal)*100}%">
            <span class="price">${r.price.toFixed(2)}</span>
            <span>${r.qty}</span>
            <span>${r.total}</span>
        </div>
    `).join('');

    bidsContainer.innerHTML = bidRows.map(r => `
        <div class="book-row bid" style="--width: ${(r.total/maxTotal)*100}%">
            <span class="price">${r.price.toFixed(2)}</span>
            <span>${r.qty}</span>
            <span>${r.total}</span>
        </div>
    `).join('');
    
    // Update spread
    if (displayAsks.length > 0 && displayBids.length > 0) {
        const bestAsk = displayAsks[displayAsks.length - 1][0];
        const bestBid = displayBids[0][0];
        spreadValue.innerText = `Spread: ${(bestAsk - bestBid).toFixed(2)}`;
    }
    
    renderDepthChart(sortedBids, sortedAsks);
}

function renderDepthChart(sortedBids, sortedAsks) {
    const chart = document.getElementById('depth-chart');
    if (!chart) return;
    
    // Simplistic depth chart visualization
    // Center point is price. Left is bids, Right is asks
    let maxDepth = 0;
    const bidBars = sortedBids.slice(0, 20).map(b => {
        maxDepth = Math.max(maxDepth, b[1]);
        return b[1];
    }).reverse(); // highest bid on rightmost side of green
    
    const askBars = sortedAsks.slice(-20).map(a => {
        maxDepth = Math.max(maxDepth, a[1]);
        return a[1];
    });

    if (maxDepth === 0) return;

    let html = '';
    bidBars.forEach(b => {
        html += `<div class="depth-bar bid" style="height: ${(b/maxDepth)*100}%"></div>`;
    });
    askBars.forEach(a => {
        html += `<div class="depth-bar ask" style="height: ${(a/maxDepth)*100}%"></div>`;
    });
    
    chart.innerHTML = html;
}

// Update throughput every sec
setInterval(() => {
    tThroughput.innerText = `${tradesCount} ord/sec`;
    tradesCount = 0; // Reset for real-time per second calculation
}, 1000);

// For testing purposes, if no data comes over WS
setTimeout(() => {
    if (bids.size === 0 && asks.size === 0) {
        // Mock data
        setInterval(() => {
            const side = Math.random() > 0.5 ? 'BUY' : 'SELL';
            const price = side === 'BUY' ? 49950 + Math.floor(Math.random() * 50) : 50000 + Math.floor(Math.random() * 50);
            const qty = Math.floor(Math.random() * 10) + 1;
            
            handleOrderEvent({type:'LIMIT', side, price, qty});
            if (Math.random() > 0.7) {
                handleTradeEvent({price, qty, side});
                tradesCount++;
            }
            
            renderOrderBook();
        }, 100);
    }
}, 3000);
