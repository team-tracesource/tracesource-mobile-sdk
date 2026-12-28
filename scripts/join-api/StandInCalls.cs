using System.Collections.Concurrent;
using FastEndpoints;
using FluentValidation;
using MongoDB.Bson;
using MongoDB.Driver;
using TraceSource.Api.Extensions;
using TraceSource.Api.Models;
using TraceSource.Api.Services.Developer;

// Test only. The staff calls the Api does not have yet, kept in memory, behind the Api's real door:
// its tokens, limits, Idempotency-Key and errors. Delete a class here when the Api gets the real call.

/// <summary>.NET runs this before the Api starts, which also lets the Api find the calls below.</summary>
internal static class StartupHook
{
    /// <summary>The one row a throwaway database lacks: a plan that may have server keys.</summary>
    public static void Initialize()
    {
        var database = new MongoClient(Environment.GetEnvironmentVariable("MONGODB_CONNECTION_STRING"))
            .GetDatabase(Environment.GetEnvironmentVariable("MONGODB_DATABASE_NAME"));
        database.GetCollection<BsonDocument>("plans").ReplaceOne(
            new BsonDocument("_id", new ObjectId("0123456789abcdef01234567")),
            new BsonDocument { { "name", "Enterprise" }, { "price", "0" }, { "currency", "SEK" }, { "billingCycle", "monthly" }, { "status", "active" } },
            new ReplaceOptions { IsUpsert = true });
    }
}

namespace StandIn
{
    public sealed record LeaveBody { public required DateOnly FirstDay { get; init; } public required DateOnly LastDay { get; init; } }
    public sealed record ClockBody { public required DateTimeOffset At { get; init; } public string? ShiftId { get; init; } }
    public sealed class NoRules<T> : AbstractValidator<T>;

    public abstract class StaffCall : EndpointWithoutRequest<object>
    {
        /// <summary>Rows by id, each with the person it belongs to.</summary>
        protected static readonly ConcurrentDictionary<string, (string Owner, object Row)> Rows = new();

        protected string Me => HttpContext.DeveloperCaller().Identity;

        protected void Open(bool changes = false) =>
            Definition.DeveloperRoute(DeveloperCredentialKind.EndUser, DeveloperScopes.SchedulingSelf, needsIdempotencyKey: changes);

        protected object Keep(string id, object row) { Rows[id] = (Me, row); return row; }

        protected Task Page(string kind) => this.SendSuccessAsync<object>(new
        {
            items = Rows.Where(row => row.Key.StartsWith(kind) && row.Value.Owner == Me).Select(row => row.Value.Row),
            nextCursor = (string?)null,
        });
    }

    public sealed class MyShifts : StaffCall
    {
        public override void Configure() { Get("/scheduling/me/shifts"); Open(); }

        public override Task HandleAsync(CancellationToken ct)
        {
            var start = DateTime.UtcNow.Date.AddDays(1).AddHours(7);
            return this.SendSuccessAsync<object>(new
            {
                items = new[] { new { shiftId = $"shift-of-{HttpContext.DeveloperCaller().UserId}", roleId = "desk", siteId = "city",
                    timeZone = "Europe/Stockholm", startsAt = start, endsAt = start.AddHours(8), updatedAt = DateTime.UtcNow } },
                nextCursor = (string?)null,
            }, ct: ct);
        }
    }

    public sealed class RequestLeave : StaffCall
    {
        public override void Configure() { Post("/scheduling/me/leave-requests"); Open(changes: true); }

        public override async Task HandleAsync(CancellationToken ct)
        {
            if (await this.ReadDeveloperBodyAsync(new NoRules<LeaveBody>(), ct) is not { } body) return;
            var id = $"req_{Guid.NewGuid():N}";
            await this.SendSuccessAsync(Keep(id, new
            {
                requestId = id, type = "leave", status = "waiting", staffId = HttpContext.DeveloperCaller().UserId, createdAt = DateTime.UtcNow,
                leave = new { firstDay = body.FirstDay, lastDay = body.LastDay, clashingShiftIds = Array.Empty<string>() },
            }), statusCode: 201, ct: ct);
        }
    }

    public sealed class MyRequests : StaffCall
    {
        public override void Configure() { Get("/scheduling/me/requests"); Open(); }
        public override Task HandleAsync(CancellationToken ct) => Page("req_");
    }

    public sealed class WithdrawRequest : StaffCall
    {
        public override void Configure() { Delete("/scheduling/me/requests/{requestId}"); Open(); }

        public override async Task HandleAsync(CancellationToken ct)
        {
            var id = Route<string>("requestId")!;
            if (!Rows.TryGetValue(id, out var row) || row.Owner != Me) { await this.SendNotFoundAsync("Not found.", ct); return; }
            Rows.TryRemove(id, out _);
            HttpContext.Response.StatusCode = 204;
            HttpContext.MarkResponseStart();
        }
    }

    public sealed class ClockIn : StaffCall
    {
        public override void Configure() { Post("/scheduling/me/clock-in"); Open(changes: true); }

        public override async Task HandleAsync(CancellationToken ct)
        {
            if (await this.ReadDeveloperBodyAsync(new NoRules<ClockBody>(), ct) is not { } body) return;
            // Without the token on purpose: work that has started goes on when the phone hangs up.
            if (body.ShiftId == "slow") await Task.Delay(TimeSpan.FromSeconds(9), CancellationToken.None);
            var id = $"tim_{Guid.NewGuid():N}";
            await this.SendSuccessAsync(Keep(id, new
            {
                entryId = id, staffId = HttpContext.DeveloperCaller().UserId, shiftId = body.ShiftId, clockedInAt = body.At.UtcDateTime,
                status = "open", receivedInAt = DateTime.UtcNow, sentLate = false,
            }), statusCode: 201, ct: ct);
        }
    }

    public sealed class MyTimes : StaffCall
    {
        public override void Configure() { Get("/scheduling/me/time-entries"); Open(); }
        public override Task HandleAsync(CancellationToken ct) => Page("tim_");
    }
}
