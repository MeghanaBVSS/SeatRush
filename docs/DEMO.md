# Five-minute demo

The dataset is the same on every fresh database: 17 fictional events in six venues, with believable sales and one running flash sale (Cassette Summer). To start again from it, run `scripts/stop.ps1 -DeleteData` and then `scripts/start.ps1`.

**Before you begin:** run `scripts/start.ps1` and `scripts/demo.ps1`. Open one normal and one private browser window. Sign in as Alex in the first and create a new account in the second.

| Minute | Do | Say |
|---|---|---|
| 0:00 | Open the home page, then **The Tinker's Moon** | "Selling a seat twice is the one thing this system must never do." |
| 0:30 | Choose seats side by side in both windows. Hold two in the first | "The other browser sees it at once. Redis turns losers away early, but PostgreSQL makes the decision." |
| 1:15 | Refresh the checkout page | "The clock belongs to the server. Refreshing gains and loses nothing." |
| 1:30 | Pay with **Decline**, then with **Approve** | "The hold survives a refusal. The webhook is signed, and sending it twice changes nothing." |
| 2:15 | Open the tickets, then cancel the booking | "Cancelling and refunding are separate steps, so a payment provider that is down cannot lose the refund." |
| 2:45 | Open **Halcyon Drive** and paste its `/seats` address directly | "The waiting room is enforced by the API. The page only shows it." |
| 3:15 | Sign in as the administrator. Show the overview and the history | "These numbers come from the same tables that the sale uses." |
| 4:00 | Open [the performance report](PERFORMANCE.md) | "10,000 customers, 100 seats, 100 sold. Then we asked the database, not the load tool." |
| 4:40 | Show the four layers in [the architecture](ARCHITECTURE.md#how-a-seat-is-sold-once) | "If Redis fails, sales get slower. They do not get wrong." |

**If someone asks for a live crowd:** open **Administration → Engineering Lab**, choose **Bad day** and run it. 500 people buy while Redis and Kafka fail, and the page checks the database at the end. It takes about a minute.

**With a phone:** start with `scripts/start.ps1 -Phone`, buy a ticket at the address it prints, and scan the QR code. Then open **Door scanner** in the account menu as the administrator, scan the same ticket twice, and refresh the phone.
